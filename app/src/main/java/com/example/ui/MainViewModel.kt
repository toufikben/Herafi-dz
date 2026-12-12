package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CraftsmanRepository
import com.example.data.ServiceRequestRepository
import com.example.data.ServiceRequestResult
import com.example.data.db.AppDatabase
import com.example.data.db.CraftsmanEntity
import com.example.data.db.ReviewEntity
import com.example.data.db.ServiceRequestEntity
import com.example.data.remote.SupabaseApiProvider
import com.example.data.remote.SupabaseCraftsmanSync
import com.example.data.remote.SyncResult
import com.example.data.model.AlgeriaWilayas
import com.example.data.model.AppLanguage
import com.example.ui.Localization
import com.example.data.prefs.AppPreferencesManager
import com.example.data.model.SortOption
import com.example.data.model.TradeCategories
import com.example.data.model.TradeCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

enum class MainTab {
    EXPLORE,
    SAVED,
    VIP,
    ADD_WORKER
}

data class UiFilterState(
    val selectedCategoryKey: String = "ALL",
    val selectedWilayaCode: Int = 0, // 0 = All Wilayas
    val searchQuery: String = "",
    val sortOption: SortOption = SortOption.HIGHEST_RATED,
    val minRatingScore: Double = 0.0,
    val activeTab: MainTab = MainTab.EXPLORE,
    val selectedLanguage: AppLanguage = AppLanguage.AR
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: CraftsmanRepository
    private val userRepository: com.example.data.UserRepository
    private lateinit var serviceRequestRepository: ServiceRequestRepository
    private lateinit var database: AppDatabase

    private val proBilling = com.example.data.billing.ProBilling(application, viewModelScope)

    /** Entitlement + purchase state for the Pro section in Settings. */
    val proUiState = proBilling.state

    val currentUser = MutableStateFlow<com.example.data.db.UserEntity?>(null)
    val showAuthDialog = MutableStateFlow(false)
    val showServiceRequestsDialog = MutableStateFlow(false)
    val showSettingsDialog = MutableStateFlow(false)
    val requestNotificationsEnabled = MutableStateFlow(true)
    val notificationIntervalSeconds = MutableStateFlow(30)
    val craftsmenNotificationEnabled = MutableStateFlow(false)
    val isCraftsmanAvailable = MutableStateFlow(true)
    val passwordUpdateInProgress = MutableStateFlow(false)
    val passwordUpdateResult = MutableStateFlow<String?>(null) // null | success message | error message
    val settingsThemeMode = MutableStateFlow("system") // system | light | dark
    val settingsSelectedLanguage = MutableStateFlow("ar")

    // Current UI language used for all multi-language UI strings
    val language: AppLanguage
        get() {
            val code = settingsSelectedLanguage.value
            return AppLanguage.entries.firstOrNull { it.code == code } ?: AppLanguage.AR
        }
    val serviceRequests = MutableStateFlow<List<ServiceRequestEntity>>(emptyList())
    val showCustomerRatingDialog = MutableStateFlow(false)
    val customerRatingRequest = MutableStateFlow<ServiceRequestEntity?>(null)
    val userNotification = MutableStateFlow<String?>(null)
    var pendingAuthAction: String? = null // "RATE", "REQUEST_SERVICE", "REQUESTS" or "ACCOUNT"

    init {
        val database = AppDatabase.getInstance(application)
        this.database = database
        proBilling.connect()
        proBilling.refreshEntitlement()
        repository = CraftsmanRepository(database.craftsmanDao())
        userRepository = com.example.data.UserRepository(database.userDao(), application)
        serviceRequestRepository = ServiceRequestRepository(
            dao = database.serviceRequestDao(),
            userRepository = userRepository,
            context = application
        )

        viewModelScope.launch {
            currentUser.value = userRepository.getSavedUser()
        }

        // Notification preferences are persisted; without this the switches
        // reverted to their defaults on every cold start.
        viewModelScope.launch {
            AppPreferencesManager.requestNotificationsEnabled(application).collect {
                requestNotificationsEnabled.value = it
            }
        }
        viewModelScope.launch {
            AppPreferencesManager.craftsmenNotificationsEnabled(application).collect {
                craftsmenNotificationEnabled.value = it
            }
        }
        viewModelScope.launch {
            AppPreferencesManager.notificationIntervalSeconds(application).collect {
                notificationIntervalSeconds.value = it
            }
        }

        // Start live request updates once the user is signed in.
        viewModelScope.launch {
            currentUser.collect { user ->
                if (user != null) startLiveRequestUpdates()
            }
        }

        // Remote data is optional during migration. Room remains the immediate source of UI data.
        viewModelScope.launch {
            when (val result = SupabaseCraftsmanSync(
                dao = database.craftsmanDao(),
                api = SupabaseApiProvider.create()
            ).refreshPublishedCraftsmen()) {
                is SyncResult.Success -> if (result.importedCount > 0) {
                    userNotification.value = Localization.Ui.text("update_success_count", language, "count" to result.importedCount.toString())
                }
                SyncResult.NotConfigured -> Unit
                is SyncResult.Failed -> {
                    // Keep the cached Room data usable; do not block the user on network failure.
                    userNotification.value = buildString {
                        append(Localization.Ui.text("update_failed_local", language))
                        result.httpCode?.let { append(" (HTTP $it)") }
                        if (result.message.isNotBlank()) append(": ${result.message}")
                    }.take(220)
                }
            }
            // Background refresh: keep the cached list current while the user browses.
            startCraftsmenSyncLoop()
        }
    }

    val filterState = MutableStateFlow(UiFilterState())

    // Bookmarks Flow
    val bookmarkIds: StateFlow<List<String>> = repository.getBookmarkIds()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Raw Craftsmen Flow
    private val allCraftsmen: StateFlow<List<CraftsmanEntity>> = repository.getAllCraftsmen()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    /**
     * The sponsored tab.
     *
     * `visibleSponsoredListings` is rebuilt whenever the wilaya filter changes,
     * because a wilaya placement is only offered to its own wilaya while a
     * national one is offered everywhere. `now` is read inside the flow rather
     * than passed once, so a listing that expires while the page is open stops
     * being drawn on the next emission instead of waiting for a restart.
     *
     * The cache is the source: the page renders from Room and the sync only
     * refreshes it, so the tab opens offline with the last paid placements.
     */
    val sponsoredListings: StateFlow<List<com.example.data.db.SponsoredListingEntity>> =
        filterState
            .map { it.selectedWilayaCode }
            .distinctUntilChanged()
            .flatMapLatest { wilaya ->
                val key = if (wilaya == 0) null else wilaya.toString()
                database.sponsoredListingDao().visibleListings(key, System.currentTimeMillis())
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

    /** Whether the signed-in user is the operator (030). Client-side gate
     *  only — the server re-checks the email inside the approval RPCs. */
    val isOperator: StateFlow<Boolean> = currentUser
        .map { com.example.data.remote.isOperatorEmail(it?.email) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = false
        )

    /** Pending ad requests for the operator queue (030); empty for everyone else. */
    private val _pendingAdRequests =
        MutableStateFlow<List<com.example.data.remote.RemoteAdRequest>>(emptyList())
    val pendingAdRequests: StateFlow<List<com.example.data.remote.RemoteAdRequest>> =
        _pendingAdRequests

    /** Every cached craftsman, for the admin flavor's manual-listing picker. */
    val adminCraftsmen = allCraftsmen

    // Pagination is intentionally kept in the ViewModel so Room remains the offline source.
    private val craftsmenPageSize = 20
    private val loadedCraftsmenCount = MutableStateFlow(craftsmenPageSize)

    // Filter and sort the cached data once per relevant state change, then expose only the loaded page.
    private val allFilteredCraftsmen: StateFlow<List<CraftsmanEntity>> = combine(
        allCraftsmen,
        filterState.debounce(250).stateIn(viewModelScope, SharingStarted.Eagerly, filterState.value),
        bookmarkIds
    ) { craftsmen, filter, bookmarks ->
        var result = craftsmen
        val bookmarkSet = bookmarks.toSet()

        // Tab filter
        if (filter.activeTab == MainTab.SAVED) {
            result = result.filter { bookmarkSet.contains(it.id) }
        }

        // Category filter
        if (filter.selectedCategoryKey != "ALL") {
            result = result.filter { it.categoryKey == filter.selectedCategoryKey }
        }

        // Wilaya filter
        if (filter.selectedWilayaCode != 0) {
            result = result.filter { it.wilayaCode == filter.selectedWilayaCode }
        }

        // Minimum rating filter
        if (filter.minRatingScore > 0) {
            result = result.filter { it.ratingScore >= filter.minRatingScore }
        }

        // Search query
        if (filter.searchQuery.isNotBlank()) {
            val q = filter.searchQuery.trim().lowercase()
            result = result.filter { worker ->
                worker.name.lowercase().contains(q) ||
                        worker.commune.lowercase().contains(q) ||
                        worker.description.lowercase().contains(q) ||
                        worker.skillsCsv.lowercase().contains(q) ||
                        TradeCategories.getByKey(worker.categoryKey).nameAr.contains(q) ||
                        TradeCategories.getByKey(worker.categoryKey).nameFr.lowercase().contains(q)
            }
        }

        // Helper ranking tier function:
        // Tier 1: Highly rated craftsmen (ratingScore >= 7.0 and ratingCount > 0)
        // Tier 2: Unrated / New craftsmen (ratingCount == 0 or ratingScore == 0.0)
        // Tier 3: Lower rated craftsmen (ratingScore < 7.0 with ratingCount > 0)
        fun getRankTier(worker: CraftsmanEntity): Int {
            return when {
                worker.ratingCount > 0 && worker.ratingScore >= 7.0 -> 1
                worker.ratingCount == 0 || worker.ratingScore == 0.0 -> 2
                else -> 3
            }
        }

        // Sorting
        when (filter.sortOption) {
            SortOption.HIGHEST_RATED -> result.sortedWith(
                compareBy<CraftsmanEntity> { getRankTier(it) }
                    .thenByDescending { it.ratingScore }
                    .thenByDescending { it.yearsExperience }
            )
            SortOption.MOST_REVIEWS -> result.sortedByDescending { it.ratingCount }
            SortOption.NEAREST -> result.sortedBy { it.distanceKmSimulated }
        }
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val filteredCraftsmen: StateFlow<List<CraftsmanEntity>> = combine(
        allFilteredCraftsmen,
        loadedCraftsmenCount
    ) { craftsmen, loadedCount ->
        craftsmen.take(loadedCount)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val hasMoreCraftsmen: StateFlow<Boolean> = combine(
        allFilteredCraftsmen,
        loadedCraftsmenCount
    ) { craftsmen, loadedCount ->
        loadedCount < craftsmen.size
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = false
    )

    private fun resetCraftsmenPagination() {
        loadedCraftsmenCount.value = craftsmenPageSize
    }

    fun loadNextCraftsmenPage() {
        if (hasMoreCraftsmen.value) {
            loadedCraftsmenCount.value += craftsmenPageSize
        }
    }

    // Selected Craftsman for Details
    val selectedCraftsmanId = MutableStateFlow<String?>(null)

    val selectedCraftsman: StateFlow<CraftsmanEntity?> = selectedCraftsmanId.flatMapLatest { id ->
        if (id == null) flowOf(null) else repository.getCraftsmanById(id)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    /**
     * The listing owned by the signed-in craftsman, for the profile editor.
     *
     * The editor used to open on a blank form with the wilaya hard-coded to 16,
     * so a craftsman anywhere else who changed one field was silently moved to
     * Algiers. It needs the existing row to start from — and it must be the
     * live row, not a one-shot read, or the form would keep showing the values
     * from before the last save.
     */
    val ownedCraftsman: StateFlow<CraftsmanEntity?> = combine(
        allCraftsmen,
        currentUser
    ) { craftsmen, user ->
        if (user != null && user.userType.equals("CRAFTSMAN", ignoreCase = true)) {
            craftsmen.firstOrNull { it.ownerId == user.id }
        } else {
            null
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    // Reviews for selected craftsman
    val selectedCraftsmanReviews: StateFlow<List<ReviewEntity>> = selectedCraftsmanId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else repository.getReviewsForCraftsman(id)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    /**
     * Requests this user already reviewed, in either direction.
     *
     * The rating button used to stay visible after a review was submitted, so a
     * second tap hit the unique constraint and surfaced a raw conflict. The list
     * lets the request row show "rated" instead of an action that cannot succeed.
     */
    val reviewedRequestIds: StateFlow<Set<String>> = currentUser
        .map { it?.id }
        .flatMapLatest { userId ->
            if (userId == null) flowOf(emptySet())
            else combine(
                database.craftsmanDao().reviewedRequestIds(userId),
                database.customerReviewDao().reviewedRequestIds(userId)
            ) { mine, theirs -> (mine + theirs).filter { it.isNotBlank() }.toSet() }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptySet()
        )

    // Show Rating Dialog
    val showRatingDialog = MutableStateFlow(false)

    // Show Service Request Dialog
    val showServiceRequestDialog = MutableStateFlow(false)
    val dialogImageUrls = MutableStateFlow<List<String>>(emptyList())

    fun selectCategory(categoryKey: String) {
        resetCraftsmenPagination()
        filterState.value = filterState.value.copy(selectedCategoryKey = categoryKey)
    }

    fun selectWilaya(wilayaCode: Int) {
        resetCraftsmenPagination()
        filterState.value = filterState.value.copy(selectedWilayaCode = wilayaCode)
    }

    fun setSearchQuery(query: String) {
        resetCraftsmenPagination()
        filterState.value = filterState.value.copy(searchQuery = query)
    }

    fun setSortOption(sortOption: SortOption) {
        resetCraftsmenPagination()
        filterState.value = filterState.value.copy(sortOption = sortOption)
    }

    fun setMinRating(minScore: Double) {
        resetCraftsmenPagination()
        filterState.value = filterState.value.copy(minRatingScore = minScore)
    }

    fun setActiveTab(tab: MainTab) {
        resetCraftsmenPagination()
        filterState.value = filterState.value.copy(activeTab = tab)
    }

    fun setLanguage(language: AppLanguage) {
        filterState.value = filterState.value.copy(selectedLanguage = language)
    }

    fun openCraftsmanDetails(id: String) {
        selectedCraftsmanId.value = id
        viewModelScope.launch {
            SupabaseCraftsmanSync(
                dao = AppDatabase.getInstance(getApplication()).craftsmanDao(),
                api = SupabaseApiProvider.create()
            ).refreshReviewsForCraftsman(id)
        }
    }

    fun closeCraftsmanDetails() {
        selectedCraftsmanId.value = null
    }

    fun toggleBookmark(id: String) {
        viewModelScope.launch {
            repository.toggleBookmark(id, bookmarkIds.value)
        }
    }

    fun openRatingDialog() {
        if (currentUser.value == null) {
            pendingAuthAction = "RATE"
            showAuthDialog.value = true
        } else {
            showRatingDialog.value = true
        }
    }

    fun closeRatingDialog() {
        showRatingDialog.value = false
    }

    fun openServiceRequestDialog() {
        if (currentUser.value == null) {
            pendingAuthAction = "REQUEST_SERVICE"
            showAuthDialog.value = true
        } else {
            dialogImageUrls.value = emptyList()
            showServiceRequestDialog.value = true
        }
    }

    fun closeServiceRequestDialog() {
        showServiceRequestDialog.value = false
        dialogImageUrls.value = emptyList()
    }

    fun openServiceRequests() {
        if (currentUser.value == null) {
            pendingAuthAction = "REQUESTS"
            showAuthDialog.value = true
        } else {
            showServiceRequestsDialog.value = true
            refreshServiceRequests()
        }
    }

    fun closeServiceRequests() {
        showServiceRequestsDialog.value = false
    }

    fun refreshServiceRequests() {
        viewModelScope.launch {
            // P2-19: flush reviews that were saved while offline before syncing requests.
            runCatching { repository.retryPendingReviews() }
            runCatching { repository.retryPendingCustomerReviews(database.customerReviewDao()) }
            // Both directions come back from the server, so the "already rated"
            // state survives a reinstall or a second device.
            runCatching {
                userRepository.getCurrentUserId()?.let { uid ->
                    repository.refreshCustomerReviews(database.customerReviewDao(), uid)
                }
            }
            val synced = serviceRequestRepository.syncPendingRequests()
            val savedUser = userRepository.getSavedUser()
            val isCraftsman = savedUser?.userType.equals("CRAFTSMAN", ignoreCase = true)
            // The manual refresh used to fetch the customer's requests even on a
            // craftsman account, where that query returns nothing: pulling to
            // refresh never picked up new work from the inbox.
            //
            // The craftsman branch then threw its own result away and reported
            // success unconditionally, so a refresh that never reached the server
            // still looked fine and the offline banner below could not appear for
            // a craftsman. Keep whatever the call returned.
            val result = if (isCraftsman) {
                serviceRequestRepository.refreshForCraftsmanDirect()
            } else {
                serviceRequestRepository.refreshCurrentUserRequests()
            }
            serviceRequests.value = if (isCraftsman) {
                serviceRequestRepository.getAssignedRequests()
            } else {
                serviceRequestRepository.getForCurrentUser().first()
            }
            if (synced > 0) userNotification.value = Localization.Ui.text("synced_banner", language, "count" to synced.toString())
            if (result.isFailure && serviceRequests.value.any { it.syncState != ServiceRequestEntity.SYNCED }) {
                userNotification.value = Localization.Ui.text("pending_local_banner", language)
            }
        }
    }

    fun retryPendingServiceRequests() {
        refreshServiceRequests()
    }

    fun updateServiceRequestStatus(remoteRequestId: String, newStatus: String) {
        viewModelScope.launch {
            val result = serviceRequestRepository.updateRequestStatus(remoteRequestId, newStatus)
            if (result.isSuccess) {
                val key = if (newStatus == com.example.data.db.ServiceRequestEntity.STATUS_COMPLETED) "completion_confirmed_ok" else "status_updated_ok"
                userNotification.value = Localization.Ui.text(key, language)
                refreshServiceRequests()
            } else {
                userNotification.value = Localization.Ui.text("status_updated_fail", language)
            }
        }
    }

    fun openRatingForRequest(request: com.example.data.db.ServiceRequestEntity) {
        val craftsmanId = request.craftsmanId ?: return
        viewModelScope.launch {
            // Ensure the craftsman is loaded/selected, then open the rating dialog.
            val localId = if (craftsmanId.startsWith("remote_")) craftsmanId else "remote_$craftsmanId"
            selectedCraftsmanId.value = localId
            if (currentUser.value == null) {
                pendingAuthAction = "RATE"
                showAuthDialog.value = true
            } else {
                showRatingDialog.value = true
            }
        }
    }

    fun rateCustomerForRequest(request: com.example.data.db.ServiceRequestEntity) {
        customerRatingRequest.value = request
        showCustomerRatingDialog.value = true
    }

    fun closeCustomerRatingDialog() {
        showCustomerRatingDialog.value = false
        customerRatingRequest.value = null
    }

    /** Craftsman -> customer review (P2-13). Requires a completed, synced request. */
    fun submitCustomerReview(
        scoreTen: Double,
        clarity: Double,
        punctuality: Double,
        paymentReliability: Double,
        respect: Double,
        comment: String
    ) {
        val request = customerRatingRequest.value ?: return
        val reviewerId = currentUser.value?.id ?: return
        val requestRemoteId = request.remoteId
        val craftsmanRemoteId = request.craftsmanId?.removePrefix("remote_")
        val customerId = request.customerId
        if (requestRemoteId.isNullOrBlank() || craftsmanRemoteId.isNullOrBlank() || customerId.isBlank()) {
            userNotification.value = Localization.Ui.text("status_updated_fail", language)
            return
        }
        viewModelScope.launch {
            val saved = repository.submitCustomerReview(
                requestId = requestRemoteId,
                customerId = customerId,
                craftsmanId = craftsmanRemoteId,
                reviewerId = reviewerId,
                scoreTen = scoreTen,
                clarity = clarity,
                punctuality = punctuality,
                paymentReliability = paymentReliability,
                respect = respect,
                comment = comment,
                tagsCsv = "",
                customerReviewDao = database.customerReviewDao()
            )
            showCustomerRatingDialog.value = false
            customerRatingRequest.value = null
            // Never claim the review was accepted when the server refused it: the
            // row is kept locally for retry, so the honest message is "saved, will
            // be sent later".
            userNotification.value = Localization.Ui.text(
                if (saved) "customer_review_saved" else "review_saved_pending",
                language
            )
        }
    }

    // ------------------------------------------------------------------
    // Live request polling: periodically refreshes the current user's
    // requests (customer or craftsman role) and shows a system notification
    // when a new request arrives or a status changes.
    // ------------------------------------------------------------------
    // Periodic craftsmen sync: pulls published profiles from Supabase every 60s so
    // new craftsmen and rating changes appear without a manual refresh.
    private fun startCraftsmenSyncLoop() {
        viewModelScope.launch {
            val sync = SupabaseCraftsmanSync(
                dao = AppDatabase.getInstance(getApplication()).craftsmanDao(),
                api = SupabaseApiProvider.create()
            )
            // The sponsored tab rides the same tick. It is a separate pull because
            // it is a separate table, but a page that refreshed on its own timer
            // would drift from the catalogue it advertises.
            val sponsored = com.example.data.remote.SponsoredListingSync(
                dao = AppDatabase.getInstance(getApplication()).sponsoredListingDao(),
                api = SupabaseApiProvider.create()
            )
            var tick = 0
            while (true) {
                try {
                    kotlinx.coroutines.delay(60_000L)
                    when (val result = sync.refreshPublishedCraftsmen()) {
                        is SyncResult.Success -> if (result.importedCount > 0) {
                            userNotification.value = Localization.Ui.text("update_success_count", language, "count" to result.importedCount.toString())
                        }
                        else -> Unit // Keep browsing on cached Room data; next tick retries.
                    }
                    // Placements change on the order of days, not seconds. Pulling
                    // them every minute would be one request per user per minute
                    // for a table that is almost always identical, so the tab is
                    // refreshed every fifth tick (five minutes) and on first run.
                    if (tick % 5 == 0) {
                        runCatching { sponsored.refresh() }
                    }
                    tick++
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Swallow transient failures; the next tick will retry.
                }
            }
        }
    }

    /** Pulls the sponsored tab once, for the first open of the page. */
    fun refreshSponsoredListings() {
        viewModelScope.launch {
            runCatching {
                com.example.data.remote.SponsoredListingSync(
                    dao = AppDatabase.getInstance(getApplication()).sponsoredListingDao(),
                    api = SupabaseApiProvider.create()
                ).refresh()
            }
            refreshPendingAdRequests()
        }
    }

    /** Operator queue (030). No-op for everyone else; RLS would return only
     *  own rows anyway, but the tab should not even ask. */
    private suspend fun refreshPendingAdRequests() {
        if (!com.example.data.remote.isOperatorEmail(currentUser.value?.email)) return
        val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken()) ?: return
        runCatching { api.getPendingAdRequests() }
            .onSuccess { _pendingAdRequests.value = it }
            // Swallow: the queue re-reads on the next tab open.
    }

    /** One-tap ad request from the craftsman's own profile (030). */
    fun submitAdRequest(tier: String) {
        // The button shows for any signed-in owner of the tapped profile,
        // but ownedCraftsman only resolves for CRAFTSMAN-typed users; fall
        // back to the owned row directly so the tap never silently no-ops.
        val rawCraftsmanId = ownedCraftsman.value?.id
            ?: allCraftsmen.value.firstOrNull { it.ownerId == currentUser.value?.id }?.id
            ?: return
        // Room stores server rows as "remote_<uuid>" (toLocalEntity); the
        // server column is a uuid, so the prefix must come off (same strip
        // refreshReviewsForCraftsman does). Sending it verbatim made every
        // ad request fail with an invalid-uuid 400.
        val craftsmanId = rawCraftsmanId.removePrefix("remote_")
        viewModelScope.launch {
            val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            val result = runCatching {
                api?.createAdRequest(
                    com.example.data.remote.AdRequestInsertBody(
                        craftsman_id = craftsmanId,
                        tier = tier
                    )
                )
            }
            val error = result.exceptionOrNull()
            if (error != null) {
                android.util.Log.w(
                    "HerafiAds",
                    "submitAdRequest failed type=${error.javaClass.name} " +
                        "httpCode=${(error as? retrofit2.HttpException)?.code()} msg=${error.message}"
                )
            }
            val key = when {
                result.isSuccess -> "ad_request_sent_ok"
                (error as? retrofit2.HttpException)?.code() == 409 -> "ad_request_duplicate"
                else -> "ad_request_failed"
            }
            userNotification.value = Localization.Ui.text(key, language)
        }
    }

    /** Operator approval (030): the RPC creates the live placement server-side. */
    fun approveAdRequest(requestId: String) {
        viewModelScope.launch {
            val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            val result = runCatching {
                api?.approveAdRequest(mapOf("p_request_id" to requestId))
            }
            userNotification.value = Localization.Ui.text(
                if (result.isSuccess) "ad_approve_ok" else "ad_request_failed",
                language
            )
            if (result.isSuccess) {
                refreshPendingAdRequests()
                refreshSponsoredListings()
            }
        }
    }

    fun rejectAdRequest(requestId: String) {
        viewModelScope.launch {
            val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            val result = runCatching {
                api?.rejectAdRequest(mapOf("p_request_id" to requestId))
            }
            userNotification.value = Localization.Ui.text(
                if (result.isSuccess) "ad_reject_ok" else "ad_request_failed",
                language
            )
            if (result.isSuccess) refreshPendingAdRequests()
        }
    }

    /** Admin flavor: create a sponsored craftsman account server-side.
     *  The Edge Function re-checks the operator email from the JWT; the
     *  client-side guard here only avoids a pointless round trip. */
    fun createAdvertiser(
        name: String, email: String, password: String, phone: String,
        whatsapp: String, categoryKey: String, wilayaCode: Int, commune: String,
        yearsExperience: Int, description: String, skillsCsv: String,
        tier: String, onResult: (Boolean) -> Unit
    ) {
        if (!com.example.data.remote.isOperatorEmail(currentUser.value?.email)) {
            onResult(false)
            return
        }
        viewModelScope.launch {
            val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            val body = mapOf<String, Any>(
                "name" to name.trim(),
                "email" to email.trim(),
                "password" to password,
                "phone" to phone.trim(),
                "whatsapp" to whatsapp.trim(),
                "category_key" to categoryKey,
                "wilaya_code" to wilayaCode.toString(),
                "commune" to commune.trim(),
                "years_experience" to yearsExperience,
                "description" to description.trim(),
                "skills_csv" to skillsCsv.trim(),
                "tier" to tier
            )
            val result = runCatching { api?.adminCreateCraftsman(body) }
            val error = result.exceptionOrNull()
            if (error != null) {
                android.util.Log.w(
                    "HerafiAds",
                    "createAdvertiser failed type=${error.javaClass.name} " +
                        "httpCode=${(error as? retrofit2.HttpException)?.code()} msg=${error.message}"
                )
            }
            val ok = result.isSuccess && result.getOrNull() != null
            userNotification.value = Localization.Ui.text(
                if (ok) "admin_created_ok" else "admin_failed", language
            )
            if (ok) refreshSponsoredListings()
            onResult(ok)
        }
    }

    /** Admin flavor: manual placement sale for an existing craftsman (032). */
    fun createManualListing(craftsmanId: String, tier: String) {
        if (!com.example.data.remote.isOperatorEmail(currentUser.value?.email)) return
        viewModelScope.launch {
            val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            val result = runCatching {
                api?.adminCreateListing(
                    mapOf(
                        "p_craftsman_id" to craftsmanId.removePrefix("remote_"),
                        "p_tier" to tier
                    )
                )
            }
            val error = result.exceptionOrNull()
            if (error != null) {
                android.util.Log.w(
                    "HerafiAds",
                    "createManualListing failed type=${error.javaClass.name} " +
                        "httpCode=${(error as? retrofit2.HttpException)?.code()} msg=${error.message}"
                )
            }
            val ok = result.isSuccess
            userNotification.value = Localization.Ui.text(
                if (ok) "ad_approve_ok" else "admin_failed", language
            )
            if (ok) refreshSponsoredListings()
        }
    }

    /** Single-flight guard: repeated sign-ins must not stack polling loops. */
    private var liveUpdatesJob: kotlinx.coroutines.Job? = null

    fun startLiveRequestUpdates() {
        if (liveUpdatesJob?.isActive == true) return
        liveUpdatesJob = viewModelScope.launch {
            var lastSnapshot = emptySet<String>()
            while (true) {
                try {
                    // The refresh interval is a user setting; polling at a fixed
                    // 30 seconds ignored it.
                    kotlinx.coroutines.delay(NotificationPolicy.pollDelayMillis(notificationIntervalSeconds.value))
                    if (currentUser.value == null) continue
                    // Offline-first: retry sending locally-persisted requests and
                    // re-uploading their pending photos once connectivity returns.
                    runCatching { serviceRequestRepository.syncPendingRequests() }
                    val savedUser = userRepository.getSavedUser()
                    val isCraftsman = savedUser?.userType.equals("CRAFTSMAN", ignoreCase = true)
                    val result = if (isCraftsman) {
                        serviceRequestRepository.refreshForCraftsmanDirect()
                    } else {
                        serviceRequestRepository.refreshCurrentUserRequests()
                    }
                    if (result.isSuccess) {
                        val requests = if (isCraftsman) {
                            serviceRequestRepository.getAssignedRequests()
                        } else {
                            serviceRequestRepository.getForCurrentUser().first()
                        }
                        serviceRequests.value = requests
                        val snapshot = requests
                            .map { "${it.remoteId ?: it.id}:${it.status}" }
                            .toSet()
                        if (NotificationPolicy.shouldNotify(requestNotificationsEnabled.value, lastSnapshot.isNotEmpty() && snapshot != lastSnapshot)) {
                            // "New" must mean a request that was not in the previous
                            // snapshot. The old code picked any open request, so an
                            // unrelated status change announced old work as new.
                            val newlyOpened = requests.firstOrNull { req ->
                                req.status == ServiceRequestEntity.STATUS_OPEN &&
                                    lastSnapshot.none { s -> s.startsWith("${req.remoteId ?: req.id}:") }
                            }
                            val statusChanged = requests.firstOrNull { req ->
                                val oldKey = lastSnapshot.firstOrNull { s -> s.startsWith("${req.remoteId ?: req.id}:") }
                                    ?.substringAfterLast(":")
                                oldKey != null && oldKey != req.status
                            }
                            // A craftsman has his own switch, which nothing used to
                            // read, and he is only alerted about genuinely new work.
                            val shouldAlert = if (isCraftsman) {
                                NotificationPolicy.shouldAlertCraftsman(craftsmenNotificationEnabled.value, newlyOpened != null)
                            } else {
                                true
                            }
                            if (shouldAlert) {
                                val title = if (isCraftsman && newlyOpened != null) Localization.Ui.text("new_request_title", language) else Localization.Ui.text("status_change_title", language)
                                val body = when {
                                    isCraftsman && newlyOpened != null -> Localization.Ui.text("new_request_body", language)
                                    !isCraftsman && statusChanged != null -> Localization.Ui.text("status_change_body", language, "status" to when (statusChanged.status) { ServiceRequestEntity.STATUS_OPEN -> Localization.Ui.text("status_open", language); ServiceRequestEntity.STATUS_QUOTED -> Localization.Ui.text("status_quoted", language); ServiceRequestEntity.STATUS_ACCEPTED -> Localization.Ui.text("status_accepted", language); ServiceRequestEntity.STATUS_IN_PROGRESS -> Localization.Ui.text("status_in_progress", language); ServiceRequestEntity.STATUS_COMPLETED -> Localization.Ui.text("status_completed", language); ServiceRequestEntity.STATUS_CANCELLED -> Localization.Ui.text("status_cancelled", language); else -> statusChanged.status })
                                    else -> Localization.Ui.text("requests_update_body", language)
                                }
                                com.example.ui.notifications.RequestNotifier.notify(
                                    getApplication(),
                                    title = title,
                                    body = body
                                )
                            }
                        }
                        lastSnapshot = snapshot
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                                } catch (_: Throwable) {
                    // Swallow transient failures; the next tick will retry.
                }
            }
        }
    }

    fun updateDialogImageUrls(urls: List<String>) {
        dialogImageUrls.value = urls
    }

    fun submitServiceRequest(
        requestId: String,
        categoryKey: String,
        wilayaCode: String,
        commune: String,
        description: String,
        imageUrls: List<String>
    ) {
        val craftsmanId = selectedCraftsmanId.value ?: return
        // Photos arrive with the call, not from a mutable field: the screen used to
        // submit first and set `dialogImageUrls` on the next line, so the value
        // read here was always the empty list installed by
        // openServiceRequestDialog() and every request was created without photos.
        //
        // requestId comes from the dialog too: the photos were uploaded under that
        // id, and the row has to carry it or the server picks its own and the
        // photo folder stops resolving to this request.
        dialogImageUrls.value = emptyList()
        viewModelScope.launch {
            when (val result = serviceRequestRepository.createRequest(
                requestId = requestId,
                craftsmanId = craftsmanId,
                categoryKey = categoryKey,
                wilayaCode = wilayaCode,
                commune = commune,
                description = description,
                imageUrls = imageUrls
            )) {
                is ServiceRequestResult.Success -> userNotification.value = Localization.Ui.text("request_sent_ok", language)
                is ServiceRequestResult.SavedOffline -> userNotification.value = Localization.Ui.text("request_saved_local", language)
                is ServiceRequestResult.Error -> userNotification.value = when (result.message) {
                    "auth_required" -> Localization.Ui.text("login_required", language)
                    "description_invalid" -> Localization.Ui.text("description_hint", language)
                    "craftsman_not_registered" -> Localization.Ui.text("craftsman_not_registered", language)
                    else -> Localization.authErrorMessage(language, "error_auth_unknown")
                }
            }
            showServiceRequestDialog.value = false
        }
    }

    fun openAuthDialog(action: String? = "ACCOUNT") {
        pendingAuthAction = action
        showAuthDialog.value = true
    }

    fun closeAuthDialog() {
        showAuthDialog.value = false
        pendingAuthAction = null
    }

    fun requestPhoneOtp(phone: String, onSent: () -> Unit, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            val error = userRepository.requestPhoneOtp(phone)
            if (error == null) onSent() else onResult(error)
        }
    }

    fun verifyPhoneOtp(
        phone: String,
        token: String,
        fullName: String,
        userType: String,
        wilayaCode: Int,
        categoryKey: String,
        whatsapp: String,
        commune: String,
        yearsExperience: Int,
        description: String,
        skillsCsv: String,
        onResult: (String?) -> Unit
    ) {
        viewModelScope.launch {
            when (val res = userRepository.verifyPhoneOtp(phone, token, fullName, userType, wilayaCode)) {
                is com.example.data.AuthResult.Success -> {
                    currentUser.value = res.user
                    if (userType.equals("CRAFTSMAN", ignoreCase = true)) {
                        val registered = repository.registerNewCraftsman(
                            ownerId = res.user.id,
                            name = fullName,
                            categoryKey = categoryKey,
                            phone = phone,
                            whatsapp = whatsapp,
                            wilayaCode = wilayaCode,
                            commune = commune,
                            yearsExperience = yearsExperience,
                            description = description,
                            skillsCsv = skillsCsv
                        )
                        if (registered.isSuccess) syncOwnedCraftsmanAfterLogin(res.user.id)
                    }
                    showAuthDialog.value = false
                    userNotification.value = Localization.Ui.text("login_success", language, "name" to res.user.fullName)
                    if (pendingAuthAction == "RATE") showRatingDialog.value = true
                    else if (pendingAuthAction == "REQUEST_SERVICE") showServiceRequestDialog.value = true
                    else if (pendingAuthAction == "REQUESTS") {
                        showServiceRequestsDialog.value = true
                        refreshServiceRequests()
                    }
                    pendingAuthAction = null
                    onResult(null)
                }
                is com.example.data.AuthResult.EmailConfirmationRequired -> onResult("error_email_confirmation_required")
                is com.example.data.AuthResult.Error -> onResult(res.messageKey)
            }
        }
    }

    fun rememberedEmail(): String = userRepository.rememberedEmail()

    fun rememberedPassword(): String = userRepository.rememberedPassword()

    /**
     * @param rememberPassword null (default) leaves any remembered credentials
     * untouched — the main app's dialog never asks. The admin gate passes its
     * checkbox: true stores the credentials in the encrypted prefs on success,
     * false clears them.
     */
    fun loginUser(
        email: String,
        password: String,
        rememberPassword: Boolean? = null,
        onResult: (String?) -> Unit
    ) {
        viewModelScope.launch {
            when (val res = userRepository.loginUser(email, password)) {
                is com.example.data.AuthResult.Success -> {
                    when (rememberPassword) {
                        true -> userRepository.saveRememberedCredentials(email, password)
                        false -> userRepository.clearRememberedCredentials()
                        null -> Unit
                    }
                    currentUser.value = res.user
                    if (res.user.userType.equals("CRAFTSMAN", ignoreCase = true)) {
                        syncOwnedCraftsmanAfterLogin(res.user.id)
                    }
                    showAuthDialog.value = false
                    userNotification.value = Localization.Ui.text("login_success", language, "name" to res.user.fullName)
                    if (pendingAuthAction == "RATE") {
                        showRatingDialog.value = true
                    } else if (pendingAuthAction == "REQUEST_SERVICE") {
                        showServiceRequestDialog.value = true
                    } else if (pendingAuthAction == "REQUESTS") {
                        showServiceRequestsDialog.value = true
                        refreshServiceRequests()
                    }
                    pendingAuthAction = null
                    onResult(null)
                }
                is com.example.data.AuthResult.EmailConfirmationRequired -> {
                    onResult("error_email_confirmation_required")
                }
                is com.example.data.AuthResult.Error -> {
                    onResult(res.messageKey)
                }
            }
        }
    }

    fun registerUser(
        fullName: String,
        email: String,
        password: String,
        phone: String = "",
        wilayaCode: Int = 16,
        onResult: (String?) -> Unit
    ) {
        viewModelScope.launch {
            when (val res = userRepository.registerUser(fullName, email, password, "CLIENT", phone, wilayaCode)) {
                is com.example.data.AuthResult.Success -> {
                    currentUser.value = res.user
                    showAuthDialog.value = false
                    userNotification.value = Localization.Ui.text("client_created_success", language, "name" to res.user.fullName)
                    if (pendingAuthAction == "RATE") {
                        showRatingDialog.value = true
                    } else if (pendingAuthAction == "REQUEST_SERVICE") {
                        showServiceRequestDialog.value = true
                    } else if (pendingAuthAction == "REQUESTS") {
                        showServiceRequestsDialog.value = true
                        refreshServiceRequests()
                    }
                    pendingAuthAction = null
                    onResult(null)
                }
                is com.example.data.AuthResult.EmailConfirmationRequired -> {
                    showAuthDialog.value = false
                    userNotification.value = Localization.authErrorMessage(
                        filterState.value.selectedLanguage,
                        "email_confirmation_sent"
                    )
                    pendingAuthAction = null
                    onResult(null)
                }
                is com.example.data.AuthResult.Error -> {
                    onResult(res.messageKey)
                }
            }
        }
    }

    fun registerCraftsmanUser(
        fullName: String,
        email: String,
        password: String,
        categoryKey: String,
        phone: String,
        whatsapp: String,
        wilayaCode: Int,
        commune: String,
        yearsExperience: Int,
        description: String,
        skillsCsv: String,
        onResult: (String?) -> Unit
    ) {
        viewModelScope.launch {
            when (val res = userRepository.registerUser(fullName, email, password, "CRAFTSMAN", phone, wilayaCode)) {
                is com.example.data.AuthResult.Success -> {
                    currentUser.value = res.user
                    // Add craftsman profile to directory
                    val registered = repository.registerNewCraftsman(
                        ownerId = res.user.id,
                        name = fullName,
                        categoryKey = categoryKey,
                        phone = phone,
                        whatsapp = whatsapp,
                        wilayaCode = wilayaCode,
                        commune = commune,
                        yearsExperience = yearsExperience,
                        description = description,
                        skillsCsv = skillsCsv
                    )
                    if (registered.isFailure) {
                        // Keep the account: the profile can be completed later from Settings.
                        showAuthDialog.value = false
                        userNotification.value = Localization.Ui.text("profile_incomplete", language)
                        pendingAuthAction = null
                        onResult(null)
                        return@launch
                    }
                    val syncResult = SupabaseCraftsmanSync(
                        dao = AppDatabase.getInstance(getApplication()).craftsmanDao(),
                        api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
                    ).upsertOwnedCraftsman(
                        ownerId = res.user.id,
                        local = registered.getOrThrow()
                    )
                    showAuthDialog.value = false
                    userNotification.value = if (syncResult is SyncResult.Failed) {
                        Localization.Ui.text("profile_saved_local", language)
                    } else {
                        Localization.Ui.text("craftsman_registered_success", language)
                    }
                    pendingAuthAction = null
                    onResult(null)
                }
                is com.example.data.AuthResult.EmailConfirmationRequired -> {
                    repository.registerNewCraftsman(
                        ownerId = res.userId,
                        name = fullName,
                        categoryKey = categoryKey,
                        phone = phone,
                        whatsapp = whatsapp,
                        wilayaCode = wilayaCode,
                        commune = commune,
                        yearsExperience = yearsExperience,
                        description = description,
                        skillsCsv = skillsCsv
                    )
                    showAuthDialog.value = false
                    userNotification.value = Localization.authErrorMessage(
                        filterState.value.selectedLanguage,
                        "email_confirmation_sent"
                    )
                    pendingAuthAction = null
                    onResult(null)
                }
                is com.example.data.AuthResult.Error -> {
                    onResult(res.messageKey)
                }
            }
        }
    }

    private fun syncOwnedCraftsmanAfterLogin(ownerId: String) {
        viewModelScope.launch {
            val sync = SupabaseCraftsmanSync(
                dao = AppDatabase.getInstance(getApplication()).craftsmanDao(),
                api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            )
            val local = repository.getCraftsmanByOwnerId(ownerId)
            val result = if (local != null) {
                sync.upsertOwnedCraftsman(ownerId, local)
            } else {
                sync.restoreOwnedCraftsman(ownerId)
            }
            if (result is SyncResult.Failed) {
                userNotification.value = Localization.Ui.text("profile_sync_failed", language)
            }
        }
    }

    fun logoutUser() {
        userRepository.logoutUser()
        currentUser.value = null
        showSettingsDialog.value = false
        // Drop everything that belongs to the account that just left. The
        // request dialog opens before its refresh finishes, and a failed
        // refresh falls back to the cache, so a row left in memory or on disk
        // was readable by the next account on a shared device.
        serviceRequests.value = emptyList()
        showServiceRequestsDialog.value = false
        showRatingDialog.value = false
        showCustomerRatingDialog.value = false
        customerRatingRequest.value = null
        selectedCraftsmanId.value = null
        dialogImageUrls.value = emptyList()
        viewModelScope.launch {
            // Server-backed rows re-sync on the next sign-in; locally queued
            // requests are kept because they belong to their author and have no
            // remoteId. Favourites have no owner column at all, so they go.
            runCatching { database.serviceRequestDao().deleteSyncedRemoteRequests() }
            runCatching { database.craftsmanDao().clearBookmarks() }
        }
        userNotification.value = Localization.Ui.text("logged_out", language)
    }

    /** Admin flavor gate: a non-operator sign-in is signed straight back out. */
    fun rejectNonOperator() {
        logoutUser()
        userNotification.value = Localization.Ui.text("admin_wrong_account", language)
    }

    // ------------------------------------------------------------------
    // Settings screen: account (password change, logout), notification
    // preferences, and craftsman profile editing / reset.
    // ------------------------------------------------------------------
    fun openSettings() {
        val user = currentUser.value
        if (user != null && user.userType.equals("CRAFTSMAN", ignoreCase = true)) {
            viewModelScope.launch {
                val local = repository.getCraftsmanByOwnerId(user.id)
                isCraftsmanAvailable.value = local?.isAvailable ?: true
            }
        }
        // Entitlement may have changed server-side since the last read.
        proBilling.refreshEntitlement()
        showSettingsDialog.value = true
    }

    fun closeSettings() {
        showSettingsDialog.value = false
        passwordUpdateResult.value = null
    }

    /** Launch the Play Billing flow for the Pro subscription (monthly or annual). */
    fun buyPro(activity: android.app.Activity, productId: String) {
        proBilling.launchPurchase(activity, productId)
    }

    /** Launch the Play Billing flow for a one-time sponsored boost (wilaya or national). */
    fun buyBoost(activity: android.app.Activity, productId: String) {
        proBilling.launchPurchase(activity, productId)
    }

    fun refreshProEntitlement() = proBilling.refreshEntitlement()

    /**
     * "Advertise here" opens the onboarding page that explains the placement and
     * hands the buyer a WhatsApp/Telegram conversation.
     *
     * The app never takes a payment for a placement: it is a broker, and the
     * money changes hands outside it (see `docs/monetization-plan.md`). This
     * state is the single switch the page reads, so the same button works from
     * the empty tab, the card footer and the pre-login page.
     */
    val showAdvertisePage = MutableStateFlow(false)

    fun openAdvertisePage() {
        showAdvertisePage.value = true
    }

    fun closeAdvertisePage() {
        showAdvertisePage.value = false
    }

    fun changePassword(newPassword: String) {
        if (passwordUpdateInProgress.value) return
        viewModelScope.launch {
            passwordUpdateInProgress.value = true
            passwordUpdateResult.value = null
            val ok = runCatching { userRepository.changePassword(newPassword) }.getOrDefault(false)
            passwordUpdateResult.value = if (ok) {
                Localization.Ui.text("password_changed_ok", language)
            } else {
                Localization.Ui.text("password_changed_fail", language)
            }
            passwordUpdateInProgress.value = false
        }
    }

    fun toggleRequestNotifications(enabled: Boolean) {
        requestNotificationsEnabled.value = enabled
        viewModelScope.launch {
            AppPreferencesManager.setRequestNotificationsEnabled(getApplication(), enabled)
        }
    }

    fun toggleCraftsmanNotifications(enabled: Boolean) {
        craftsmenNotificationEnabled.value = enabled
        viewModelScope.launch {
            AppPreferencesManager.setCraftsmenNotificationsEnabled(getApplication(), enabled)
        }
    }

    fun updateNotificationInterval(seconds: Int) {
        notificationIntervalSeconds.value = seconds
        viewModelScope.launch {
            AppPreferencesManager.setNotificationIntervalSeconds(getApplication(), seconds)
        }
    }
    fun setThemeMode(mode: String) {
        settingsThemeMode.value = mode
        viewModelScope.launch {
            AppPreferencesManager.setThemeMode(getApplication<Application>(), AppPreferencesManager.ThemeMode.from(mode))
        }
    }
    fun setLanguage(code: String) {
        settingsSelectedLanguage.value = code
        viewModelScope.launch {
            // Persisting updates the DataStore flow observed by MainActivity,
            // which applies the language to the configuration immediately.
            AppPreferencesManager.setLanguage(getApplication<Application>(), code)
        }
    }

    fun toggleCraftsmanAvailability(available: Boolean) {
        isCraftsmanAvailable.value = available
        viewModelScope.launch {
            val uid = userRepository.getCurrentUserId() ?: return@launch
            val existing = repository.getCraftsmanByOwnerId(uid)
            if (existing == null) {
                // No profile yet: never auto-create one. registerNewCraftsman requires a
                // real phone number, so creating a blank profile here would throw and kill
                // the coroutine. Send the user to complete the profile instead.
                isCraftsmanAvailable.value = false
                showSettingsDialog.value = true
                userNotification.value = Localization.Ui.text("profile_required_first", language)
                return@launch
            }
            val local = existing
            repository.updateOwnedCraftsmanAvailability(local.id, available)
            val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            val body = com.example.data.remote.UpsertCraftsmanBody(
                owner_id = uid,
                name = local.name,
                category_key = local.categoryKey,
                wilaya_code = AlgeriaWilayas.normalizeCode(local.wilayaCode).toString(),
                commune = local.commune,
                phone = local.phone,
                whatsapp = local.whatsapp.ifBlank { local.phone },
                description = local.description,
                years_experience = local.yearsExperience,
                skills_csv = local.skillsCsv,
                status = if (available) "published" else "pending",
                is_available = available
            )
            val syncResult = runCatching {
                api?.updateOwnedCraftsman(ownerId = "eq.$uid", body = body)?.firstOrNull()
            }
            if (syncResult.isFailure || syncResult.getOrNull() == null) {
                userNotification.value = Localization.Ui.text("availability_local", language)
            } else {
                userNotification.value = if (available) Localization.Ui.text("now_available", language) else Localization.Ui.text("now_unavailable", language)
            }
        }
    }

    /**
     * Persist the craftsman profile editor's fields.
     *
     * The editor used to send a single `|`-joined string that was split here,
     * with `if (parts.size != 6) return` for safety. A description containing a
     * pipe produced seven parts, the whole edit was dropped, and the dialog had
     * already displayed "Saved successfully". The dialog now hands over a typed
     * value object, so there is no delimiter to collide with.
     *
     * The values replace the row rather than being merged with "blank means
     * unchanged": the form opens on the current values, so an empty field is an
     * intentional empty value and must be honoured — that is how a craftsman
     * deletes an optional description.
     */
    fun saveCraftsmanProfile(edit: com.example.ui.components.CraftsmanProfileEdit) {
        val uid = userRepository.getCurrentUserId()
        if (uid == null) {
            userNotification.value = Localization.Ui.text("login_required", language)
            return
        }
        viewModelScope.launch {
            val local = repository.getCraftsmanByOwnerId(uid)
            if (local == null) {
                // Nothing to edit yet: the craftsman must publish a listing
                // first, and a new one requires a name and a phone.
                userNotification.value = Localization.Ui.text("profile_incomplete", language)
                return@launch
            }

            val newName = edit.name.trim()
            val newPhone = edit.phone.trim()

            // The column checks are the contract: the name is 2..120 characters
            // and the phone is 8..30. Report it instead of writing a row the
            // server will reject.
            if (newName.length < 2 || newPhone.length < 8) {
                userNotification.value = Localization.Ui.text("profile_incomplete", language)
                return@launch
            }

            repository.updateOwnedCraftsmanProfile(
                id = local.id,
                name = newName,
                phone = newPhone,
                wilayaCode = AlgeriaWilayas.normalizeCode(edit.wilayaCode),
                commune = edit.commune,
                description = edit.description,
                available = local.isAvailable
            )
            val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            val body = com.example.data.remote.UpsertCraftsmanBody(
                owner_id = uid,
                name = newName,
                category_key = local.categoryKey,
                wilaya_code = AlgeriaWilayas.normalizeCode(edit.wilayaCode).toString(),
                commune = edit.commune,
                phone = newPhone,
                whatsapp = local.whatsapp.ifBlank { newPhone },
                description = edit.description,
                years_experience = local.yearsExperience,
                skills_csv = local.skillsCsv,
                status = if (local.isAvailable) "published" else "pending",
                is_available = local.isAvailable
            )
            val syncResult = runCatching {
                api?.updateOwnedCraftsman(ownerId = "eq.$uid", body = body)?.firstOrNull()
            }
            if (syncResult.isFailure || syncResult.getOrNull() == null) {
                userNotification.value = Localization.Ui.text("profile_edits_local", language)
            } else {
                userNotification.value = Localization.Ui.text("profile_updated_ok", language)
            }
        }
    }

    fun resetCraftsman() {
        val uid = userRepository.getCurrentUserId() ?: return
        viewModelScope.launch {
            val local = repository.getCraftsmanByOwnerId(uid)
            if (local != null) {
                repository.deleteOwnedCraftsman(local.id)
            }
            // REST DELETE on craftsmen is not reliably supported; reset the remote row to
            // the unverified "pending" state so it disappears from the published directory.
            val api = SupabaseApiProvider.create(userRepository.getSupabaseAccessToken())
            if (local != null) {
                val pendingBody = com.example.data.remote.UpsertCraftsmanBody(
                    owner_id = uid,
                    name = local.name,
                    category_key = local.categoryKey,
                    wilaya_code = AlgeriaWilayas.normalizeCode(local.wilayaCode).toString(),
                    commune = local.commune,
                    phone = local.phone,
                    whatsapp = local.whatsapp.ifBlank { null },
                    description = local.description,
                    years_experience = local.yearsExperience,
                    skills_csv = local.skillsCsv,
                    status = "pending",
                    is_available = false
                )
                runCatching { api?.updateOwnedCraftsman(ownerId = "eq.$uid", body = pendingBody) }
            }
            userNotification.value = Localization.Ui.text("profile_reset_ok", language)
            closeSettings()
        }
    }

    fun submitRating(
        reviewerName: String,
        scoreTen: Double,
        comment: String,
        qualityScore: Double,
        punctualityScore: Double,
        tagsCsv: String,
        requestId: String? = null
    ) {
        val workerId = selectedCraftsmanId.value ?: return
        viewModelScope.launch {
            // Block self-review on the UI side as well (server trigger also enforces it)
            val selectedEntity = selectedCraftsman.value
            if (selectedEntity?.ownerId != null && selectedEntity.ownerId == currentUser.value?.id) {
                userNotification.value = Localization.Ui.text("cannot_rate_self", language)
                showRatingDialog.value = false
                return@launch
            }
            val uploaded = repository.submitReview(
                craftsmanId = workerId,
                reviewerName = reviewerName,
                scoreTen = scoreTen,
                comment = comment,
                qualityScore = qualityScore,
                punctualityScore = punctualityScore,
                tagsCsv = tagsCsv,
                currentCraftsman = selectedEntity,
                currentUserId = currentUser.value?.id,
                requestId = requestId
            )
            showRatingDialog.value = false
            userNotification.value = when {
                // Nothing to verify against: a previous-review row that never
                // claims to be verified.
                requestId.isNullOrBlank() -> Localization.Ui.text("rating_added_unverified", language)
                // The review is stored on the device and retried; saying "added"
                // would claim the server accepted a review it never received.
                !uploaded -> Localization.Ui.text("review_saved_pending", language)
                else -> Localization.Ui.text("rating_added_ok", language)
            }
        }
    }

    /** Completed requests between the signed-in customer and the selected craftsman. */
    fun eligibleRequestsForRating(): List<com.example.data.db.ServiceRequestEntity> {
        val craftsman = selectedCraftsman.value ?: return emptyList()
        // Requests already reviewed by this user are not offered again: the
        // server keeps one review per request and would reject the second one.
        return com.example.data.RatingEligibility.completedRequestsFor(
            requests = serviceRequests.value,
            craftsmanId = craftsman.id,
            alreadyRated = reviewedRequestIds.value
        )
    }

    fun registerWorker(
        name: String,
        categoryKey: String,
        phone: String,
        whatsapp: String,
        wilayaCode: Int,
        commune: String,
        yearsExperience: Int,
        description: String,
        skillsCsv: String
    ) {
        viewModelScope.launch {
            val registered = repository.registerNewCraftsman(
                name = name,
                categoryKey = categoryKey,
                phone = phone,
                whatsapp = whatsapp,
                wilayaCode = wilayaCode,
                commune = commune,
                yearsExperience = yearsExperience,
                description = description,
                skillsCsv = skillsCsv
            )
            if (registered.isFailure) {
                userNotification.value = Localization.Ui.text("profile_incomplete", language)
                return@launch
            }
            filterState.value = filterState.value.copy(activeTab = MainTab.EXPLORE)
            userNotification.value = Localization.Ui.text("worker_registered_ok", language)
        }
    }

    fun clearNotification() {
        userNotification.value = null
    }

    fun clearAllFilters() {
        filterState.value = filterState.value.copy(
            selectedCategoryKey = "ALL",
            selectedWilayaCode = 0,
            searchQuery = "",
            minRatingScore = 0.0,
            sortOption = SortOption.HIGHEST_RATED
        )
    }

    override fun onCleared() {
        proBilling.release()
        super.onCleared()
    }
}
