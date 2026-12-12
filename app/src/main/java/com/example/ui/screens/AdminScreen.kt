package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AlgeriaWilayas
import com.example.data.model.AppLanguage
import com.example.data.model.TradeCategories
import com.example.ui.Localization
import com.example.ui.MainViewModel
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.NavyPrimary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Operator-only app (admin flavor): the pending queue first, then live
 * placements, then the tools to create a sponsored craftsman account and
 * manual placements. Everything here is gated twice: this screen renders
 * only for the operator email, and the server re-checks the same email
 * inside the RPCs / Edge Function, so the client gate is a convenience.
 */
@Composable
fun AdminScreen(viewModel: MainViewModel, language: AppLanguage) {
    val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()
    val isOperator by viewModel.isOperator.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val notification by viewModel.userNotification.collectAsStateWithLifecycle()
    LaunchedEffect(notification) {
        notification?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            viewModel.clearNotification()
        }
    }

    LaunchedEffect(currentUser, isOperator) {
        if (currentUser != null && !isOperator) {
            viewModel.rejectNonOperator()
        }
        if (isOperator) {
            viewModel.refreshSponsoredListings()
        }
    }

    Surface(modifier = Modifier.fillMaxSize()) {
        if (!isOperator) {
            AdminLoginGate(viewModel = viewModel, language = language)
        } else {
            AdminHome(viewModel = viewModel, language = language)
        }
    }
}

@Composable
private fun AdminLoginGate(viewModel: MainViewModel, language: AppLanguage) {
    val savedEmail = remember { viewModel.rememberedEmail() }
    var email by remember { mutableStateOf(savedEmail) }
    var password by remember { mutableStateOf(viewModel.rememberedPassword()) }
    var rememberMe by remember { mutableStateOf(savedEmail.isNotBlank()) }
    var errorKey by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.Campaign,
            contentDescription = null,
            tint = GoldAccent,
            modifier = Modifier.padding(bottom = 12.dp)
        )
        Text(
            text = Localization.Ui.text("admin_app_title", language),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.testTag("admin_gate_title")
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = Localization.Ui.text("admin_only_operator", language),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(24.dp))
        OutlinedTextField(
            value = email,
            onValueChange = { email = it.trim(); errorKey = null },
            label = { Text(Localization.emailLabel(language)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.EmailAddress }
                .testTag("admin_email_input")
        )
        Spacer(modifier = Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it; errorKey = null },
            label = { Text(Localization.passwordLabel(language)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password }
                .testTag("admin_password_input")
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().testTag("admin_remember_row")
        ) {
            Checkbox(
                checked = rememberMe,
                onCheckedChange = { rememberMe = it },
                modifier = Modifier.testTag("admin_remember_password")
            )
            Text(
                text = Localization.Ui.text("remember_password", language),
                style = MaterialTheme.typography.bodyMedium
            )
        }
        errorKey?.let { key ->
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = Localization.authErrorMessage(language, key),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("admin_login_error")
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = {
                submitting = true
                viewModel.loginUser(email.trim(), password, rememberPassword = rememberMe) { err ->
                    errorKey = err
                    submitting = false
                }
            },
            enabled = !submitting,
            modifier = Modifier.fillMaxWidth().testTag("admin_login_button")
        ) {
            Text(Localization.loginButton(language))
        }
    }
}

@Composable
private fun AdminHome(viewModel: MainViewModel, language: AppLanguage) {
    val pending by viewModel.pendingAdRequests.collectAsStateWithLifecycle()
    val listings by viewModel.sponsoredListings.collectAsStateWithLifecycle()
    val craftsmen by viewModel.adminCraftsmen.collectAsStateWithLifecycle()
    val currentUser by viewModel.currentUser.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("admin_home"),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "admin_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = Localization.Ui.text("admin_app_title", language),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    currentUser?.email?.let { mail ->
                        Text(
                            text = mail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(
                    onClick = { viewModel.logoutUser() },
                    modifier = Modifier.testTag("admin_logout_button")
                ) {
                    Text(Localization.logoutButton(language))
                }
            }
        }

        // Pending queue first: this is the screen the operator opens the app for.
        item(key = "admin_queue_title") {
            Text(
                text = Localization.Ui.text("ad_admin_title", language),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("admin_ad_requests")
            )
        }
        if (pending.isEmpty()) {
            item(key = "admin_queue_empty") {
                Text(
                    text = Localization.Ui.text("admin_queue_empty", language),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(pending, key = { "admin_req_" + it.id }) { req ->
                AdminAdRequestCard(
                    request = req,
                    language = language,
                    onApprove = { viewModel.approveAdRequest(req.id) },
                    onReject = { viewModel.rejectAdRequest(req.id) }
                )
            }
        }

        item(key = "admin_active_title") {
            Text(
                text = Localization.Ui.text("admin_active_title", language),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("admin_active_title")
            )
        }
        if (listings.isEmpty()) {
            item(key = "admin_active_empty") {
                Text(
                    text = Localization.Ui.text("admin_active_empty", language),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(listings, key = { "admin_listing_" + it.id }) { listing ->
                val tierText = if (listing.tier == "national") {
                    Localization.vipNationalBadge(language)
                } else {
                    Localization.vipWilayaBadge(language)
                }
                val ends = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(listing.endsAt))
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("admin_listing_${listing.id}")
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = listing.craftsmanName.ifBlank { listing.craftsmanId },
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall
                        )
                        val wilayaPart = listing.wilayaCode?.let { " • $it" } ?: ""
                        Text(
                            text = "$tierText$wilayaPart • $ends",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item(key = "admin_add_form") {
            AdminAddAdvertiserForm(viewModel = viewModel, language = language)
        }

        item(key = "admin_manual_form") {
            AdminManualListingForm(
                viewModel = viewModel,
                language = language,
                craftsmanNames = craftsmen.map { it.id to it.name }
            )
        }
    }
}

@Composable
private fun AdminDropdown(
    label: String,
    selectedText: String,
    options: List<String>,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(selectedText, maxLines = 1)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEachIndexed { index, option ->
                    DropdownMenuItem(
                        text = { Text(option) },
                        onClick = {
                            expanded = false
                            onSelect(index)
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdminAddAdvertiserForm(viewModel: MainViewModel, language: AppLanguage) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var whatsapp by remember { mutableStateOf("") }
    var commune by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var skills by remember { mutableStateOf("") }
    var years by remember { mutableStateOf("5") }
    var categoryIndex by remember { mutableStateOf(0) }
    var wilayaIndex by remember { mutableStateOf(15) } // 16 Alger in the sorted-by-code list
    var tier by remember { mutableStateOf("none") }
    var formError by remember { mutableStateOf(false) }

    val categories = remember { TradeCategories.list.filter { it.key != "ALL" } }
    val wilayas = remember { AlgeriaWilayas.list }

    fun catName(idx: Int): String {
        val c = categories.getOrNull(idx) ?: categories.firstOrNull() ?: return ""
        return when (language) {
            AppLanguage.AR -> c.nameAr
            AppLanguage.FR -> c.nameFr
            AppLanguage.EN -> c.nameEn
        }
    }

    fun wilayaName(idx: Int): String {
        val w = wilayas.getOrNull(idx) ?: return ""
        val n = if (language == AppLanguage.AR) w.nameAr else w.nameFr
        return "${w.code} - $n"
    }

    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(14.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text(
                text = Localization.Ui.text("admin_add_title", language),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("admin_add_title")
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text(lbl(language, "الاسم الكامل", "Nom complet", "Full name")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("admin_name_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = email, onValueChange = { email = it.trim() },
                label = { Text(Localization.emailLabel(language)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth().testTag("admin_new_email_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = password, onValueChange = { password = it },
                label = { Text(Localization.passwordLabel(language)) },
                supportingText = {
                    Text(Localization.Ui.text("admin_temp_password_hint", language))
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().testTag("admin_new_password_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = phone, onValueChange = { phone = it },
                label = { Text(Localization.phoneLabel(language)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth().testTag("admin_phone_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = whatsapp, onValueChange = { whatsapp = it },
                label = { Text(lbl(language, "رقم الواتساب", "Numéro WhatsApp", "WhatsApp number")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth().testTag("admin_whatsapp_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            AdminDropdown(
                label = lbl(language, "التخصص", "Spécialité", "Trade"),
                selectedText = catName(categoryIndex),
                options = categories.map { c ->
                    when (language) {
                        AppLanguage.AR -> c.nameAr
                        AppLanguage.FR -> c.nameFr
                        AppLanguage.EN -> c.nameEn
                    }
                },
                onSelect = { categoryIndex = it },
                modifier = Modifier.fillMaxWidth().testTag("admin_category_dropdown")
            )
            Spacer(modifier = Modifier.height(8.dp))
            AdminDropdown(
                label = lbl(language, "الولاية", "Wilaya", "Wilaya"),
                selectedText = wilayaName(wilayaIndex),
                options = wilayas.mapIndexed { i, _ -> wilayaName(i) },
                onSelect = { wilayaIndex = it },
                modifier = Modifier.fillMaxWidth().testTag("admin_wilaya_dropdown")
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = commune, onValueChange = { commune = it },
                label = { Text(lbl(language, "البلدية / الحي", "Commune / Quartier", "Commune / District")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("admin_commune_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = years, onValueChange = { years = it.filter { ch -> ch.isDigit() } },
                label = { Text(lbl(language, "سنوات الخبرة", "Années d'expérience", "Years of experience")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().testTag("admin_years_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = description, onValueChange = { description = it },
                label = { Text(lbl(language, "وصف الحرفة والتخصصات", "Description et spécialités", "Description and skills")) },
                modifier = Modifier.fillMaxWidth().testTag("admin_description_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = skills, onValueChange = { skills = it },
                label = { Text(lbl(language, "المهارات (افصل بفاصلة)", "Compétences (séparées par virgule)", "Skills (comma separated)")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("admin_skills_input")
            )
            Spacer(modifier = Modifier.height(12.dp))
            // FlowRow, not Row: three long Arabic labels do not fit one line,
            // and a Row squeezes the last chip into a vertical column of
            // one-letter lines. FlowRow wraps it whole to the next line.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = tier == "none",
                    onClick = { tier = "none" },
                    label = { Text(Localization.Ui.text("admin_tier_none", language), maxLines = 1) },
                    modifier = Modifier.testTag("admin_tier_none")
                )
                FilterChip(
                    selected = tier == "wilaya",
                    onClick = { tier = "wilaya" },
                    label = { Text(Localization.Ui.text("boost_wilaya_button", language), maxLines = 1) },
                    modifier = Modifier.testTag("admin_tier_wilaya")
                )
                FilterChip(
                    selected = tier == "national",
                    onClick = { tier = "national" },
                    label = { Text(Localization.Ui.text("boost_national_button", language), maxLines = 1) },
                    modifier = Modifier.testTag("admin_tier_national")
                )
            }
            if (formError) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = Localization.Ui.text("admin_failed", language),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = {
                    val okBasic = name.isNotBlank() && email.contains("@") &&
                        password.length >= 8 && phone.isNotBlank()
                    if (!okBasic) {
                        formError = true
                        return@Button
                    }
                    formError = false
                    val cat = categories.getOrNull(categoryIndex) ?: categories.first()
                    val wil = wilayas.getOrNull(wilayaIndex) ?: wilayas.first()
                    viewModel.createAdvertiser(
                        name = name,
                        email = email,
                        password = password,
                        phone = phone,
                        whatsapp = whatsapp.ifBlank { phone },
                        categoryKey = cat.key,
                        wilayaCode = wil.code,
                        commune = commune,
                        yearsExperience = years.toIntOrNull() ?: 0,
                        description = description,
                        skillsCsv = skills,
                        tier = tier
                    ) { ok ->
                        if (ok) {
                            name = ""; email = ""; password = ""; phone = ""
                            whatsapp = ""; commune = ""; description = ""; skills = ""
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("admin_create_button")
            ) {
                Text(Localization.Ui.text("admin_create_btn", language))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdminManualListingForm(
    viewModel: MainViewModel,
    language: AppLanguage,
    craftsmanNames: List<Pair<String, String>>
) {
    var selectedIndex by remember { mutableStateOf(0) }
    var tier by remember { mutableStateOf("wilaya") }

    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(14.dp)) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Text(
                text = Localization.Ui.text("admin_manual_title", language),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(10.dp))
            AdminDropdown(
                label = lbl(language, "الحرفي", "Artisan", "Craftsman"),
                selectedText = craftsmanNames.getOrNull(selectedIndex)?.second ?: "",
                options = craftsmanNames.map { it.second },
                onSelect = { selectedIndex = it },
                modifier = Modifier.fillMaxWidth().testTag("admin_manual_craftsman")
            )
            Spacer(modifier = Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = tier == "wilaya",
                    onClick = { tier = "wilaya" },
                    label = { Text(Localization.Ui.text("boost_wilaya_button", language), maxLines = 1) },
                    modifier = Modifier.testTag("admin_manual_tier_wilaya")
                )
                FilterChip(
                    selected = tier == "national",
                    onClick = { tier = "national" },
                    label = { Text(Localization.Ui.text("boost_national_button", language), maxLines = 1) },
                    modifier = Modifier.testTag("admin_manual_tier_national")
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = {
                    craftsmanNames.getOrNull(selectedIndex)?.let { (id, _) ->
                        viewModel.createManualListing(id, tier)
                    }
                },
                enabled = craftsmanNames.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().testTag("admin_manual_button")
            ) {
                Text(Localization.Ui.text("admin_create_btn", language))
            }
        }
    }
}

private fun lbl(language: AppLanguage, ar: String, fr: String, en: String): String =
    when (language) {
        AppLanguage.AR -> ar
        AppLanguage.FR -> fr
        AppLanguage.EN -> en
    }
