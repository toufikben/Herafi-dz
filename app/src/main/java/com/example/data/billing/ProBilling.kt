package com.example.data.billing

import android.app.Activity
import android.app.Application
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.example.BuildConfig
import com.example.data.remote.SupabaseSessionBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** What the Settings screen needs to render the Pro section. */
data class ProUiState(
    val loading: Boolean = false,
    val active: Boolean = false,
    val expiresAt: String? = null,
    val autoRenew: Boolean = false,
    val productId: String? = null,
    val purchasing: Boolean = false,
    val productsAvailable: Boolean = false,
    /** True when boost_wilaya / boost_national exist in Play Console. */
    val boostsAvailable: Boolean = false,
    /** Set when a purchase/verify failed; cleared on the next attempt. */
    val error: ProError? = null
)

enum class ProError { BILLING_UNAVAILABLE, PURCHASE_FAILED, VERIFY_FAILED, PRODUCTS_UNAVAILABLE }

private const val PRODUCT_MONTHLY = "pro_monthly"
private const val PRODUCT_ANNUAL = "pro_annual"
private const val PRODUCT_BOOST_WILAYA = "boost_wilaya"
private const val PRODUCT_BOOST_NATIONAL = "boost_national"

/**
 * Play Billing glue + entitlement refresh for the Pro subscription.
 *
 * Purchase safety model: this class never acknowledges a purchase locally and
 * never writes entitlement columns. The Edge Function verifies the token with
 * Google and writes purchases/subscriptions; acks happen server-side. The
 * client only launches the flow and re-reads the resulting state, so a
 * tampered or half-completed purchase cannot unlock anything.
 */
class ProBilling(
    private val app: Application,
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(ProUiState(loading = true))
    val state: StateFlow<ProUiState> = _state.asStateFlow()

    private var client: BillingClient? = null
    @Volatile private var products: Map<String, ProductDetails> = emptyMap()

    private val purchasesListener = PurchasesUpdatedListener { result, purchases ->
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                if (purchases.isNullOrEmpty()) {
                    _state.update { it.copy(purchasing = false) }
                } else {
                    purchases.forEach(::handlePurchase)
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED ->
                _state.update { it.copy(purchasing = false) }
            else ->
                _state.update { it.copy(purchasing = false, error = ProError.PURCHASE_FAILED) }
        }
    }

    fun connect() {
        if (client != null) return
        val newClient = BillingClient.newBuilder(app)
            .setListener(purchasesListener)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .enablePrepaidPlans()
                    .build()
            )
            .build()
        client = newClient
        newClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                    _state.update { it.copy(loading = false, productsAvailable = false) }
                    return
                }
                queryProducts()
                ackUnfinishedPurchases()
            }

            override fun onBillingServiceDisconnected() {
                // Next launchPurchase reconnects lazily.
                client = null
            }
        })
    }

    private fun queryProducts() {
        val billing = client ?: return
        fun query(ids: List<String>, type: String) {
            val params = QueryProductDetailsParams.newBuilder()
                .setProductList(
                    ids.map {
                        QueryProductDetailsParams.Product.newBuilder()
                            .setProductId(it)
                            .setProductType(type)
                            .build()
                    }
                )
                .build()
            billing.queryProductDetailsAsync(params) { result, detailsResult ->
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    products = products + detailsResult.productDetailsList.associateBy { it.productId }
                }
                _state.update {
                    it.copy(
                        loading = false,
                        productsAvailable = products.keys.any { id -> id == PRODUCT_MONTHLY || id == PRODUCT_ANNUAL },
                        boostsAvailable = products.keys.any { id -> id == PRODUCT_BOOST_WILAYA || id == PRODUCT_BOOST_NATIONAL }
                    )
                }
            }
        }
        query(listOf(PRODUCT_MONTHLY, PRODUCT_ANNUAL), BillingClient.ProductType.SUBS)
        query(listOf(PRODUCT_BOOST_WILAYA, PRODUCT_BOOST_NATIONAL), BillingClient.ProductType.INAPP)
    }

    /** Purchases started and killed before verification landed get retried here. */
    private fun ackUnfinishedPurchases() {
        val billing = client ?: return
        listOf(BillingClient.ProductType.SUBS, BillingClient.ProductType.INAPP).forEach { type ->
            billing.queryPurchasesAsync(
                com.android.billingclient.api.QueryPurchasesParams.newBuilder()
                    .setProductType(type)
                    .build()
            ) { result, purchases ->
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    purchases.filter { !it.isAcknowledged }.forEach(::handlePurchase)
                }
            }
        }
    }

    /** Reads the server-side entitlement. Safe to call any time. */
    fun refreshEntitlement() {
        scope.launch {
            try {
                val api = com.example.data.remote.SupabaseApiProvider.create(
                    SupabaseSessionBridge.tokenProvider?.invoke()
                ) ?: return@launch
                val row = withContext(Dispatchers.IO) { api.getMySubscription().firstOrNull() }
                val active = row != null && isEntitled(row.status, row.expires_at)
                _state.update {
                    it.copy(
                        active = active,
                        expiresAt = row?.expires_at,
                        autoRenew = row?.auto_renew ?: false,
                        productId = row?.product_id?.takeIf { id -> id.isNotBlank() },
                        loading = false
                    )
                }
            } catch (_: Exception) {
                // Offline or misconfigured backend: keep the last known state.
                _state.update { it.copy(loading = false) }
            }
        }
    }

    fun launchPurchase(activity: Activity, productId: String) {
        val billing = client ?: run {
            _state.update { it.copy(error = ProError.BILLING_UNAVAILABLE) }
            connect()
            return
        }
        val details = products[productId]
        if (details == null) {
            _state.update { it.copy(error = ProError.PRODUCTS_UNAVAILABLE) }
            return
        }
        // Subscriptions carry an offer token; one-time products have none.
        val detailsParams = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)
        details.subscriptionOfferDetails?.firstOrNull()?.offerToken?.let { detailsParams.setOfferToken(it) }
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(detailsParams.build()))
            .build()
        _state.update { it.copy(purchasing = true, error = null) }
        billing.launchBillingFlow(activity, params)
    }

    private fun handlePurchase(purchase: Purchase) {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) {
            // Pending (e.g. cash payment): leave it; it completes later via
            // onPurchasesUpdated / ackUnfinishedPurchases.
            _state.update { it.copy(purchasing = false) }
            return
        }
        val productId = purchase.products.firstOrNull()
        if (productId == null) {
            _state.update { it.copy(purchasing = false, error = ProError.PURCHASE_FAILED) }
            return
        }
        scope.launch {
            val ok = verifyWithBackend(productId, purchase.purchaseToken)
            if (ok) {
                refreshEntitlement()
                _state.update { it.copy(purchasing = false, error = null) }
            } else {
                _state.update { it.copy(purchasing = false, error = ProError.VERIFY_FAILED) }
            }
        }
    }

    private suspend fun verifyWithBackend(productId: String, token: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val base = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
                val jwt = SupabaseSessionBridge.tokenProvider?.invoke()
                    ?: return@withContext false
                val body = JSONObject()
                    .put("productId", productId)
                    .put("purchaseToken", token)
                val request = Request.Builder()
                    .url("$base/functions/v1/verify-play-purchase")
                    .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .header("Authorization", "Bearer $jwt")
                    .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .build()
                OkHttpClient().newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext false
                    val text = resp.body?.string().orEmpty()
                    JSONObject(text).optBoolean("ok", false)
                }
            } catch (_: Exception) {
                false
            }
        }

    private fun isEntitled(status: String, expiresAt: String?): Boolean {
        if (status !in setOf("active", "canceled", "in_grace_period")) return false
        val expiry = expiresAt?.let { parseIsoMillis(it) } ?: return false
        return expiry > System.currentTimeMillis()
    }

    /** Parses a Supabase timestamptz ("2026-12-31T12:00:00(.123456)(+00:00|Z)") to epoch millis. */
    private fun parseIsoMillis(raw: String): Long? = try {
        val match = Regex("""^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2})(?:\.\d+)?(Z|[+-]\d{2}:?\d{2})?$""")
            .matchEntire(raw.trim())
        if (match == null) {
            null
        } else {
            val zone = when (val z = match.groupValues[2]) {
                "", "Z" -> "+0000"
                else -> z.replace(":", "")
            }
            java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", java.util.Locale.US)
                .parse(match.groupValues[1] + zone)?.time
        }
    } catch (_: Exception) {
        null
    }

    fun release() {
        client?.endConnection()
        client = null
    }
}
