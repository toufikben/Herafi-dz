package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Share
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.billing.ProError
import com.example.data.billing.ProUiState
import com.example.data.db.CraftsmanEntity
import com.example.data.db.UserEntity
import com.example.data.model.AlgeriaWilayas
import com.example.data.model.AppLanguage
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import com.example.ui.Localization

private const val PASSWORD_MIN_LENGTH = 8

/**
 * Settings screen: account (password change, logout), notification
 * preferences, and craftsman profile reset / editing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDialog(
    currentUser: UserEntity?,
    isCraftsman: Boolean,
    language: AppLanguage,
    requestNotificationsEnabled: Boolean,
    notificationIntervalSeconds: Int,
    isCraftsmanAvailable: Boolean,
    craftsmenNotificationEnabled: Boolean,
    isUpdatingPassword: Boolean,
    passwordResult: String?, // Success message | null | error message
    currentCraftsman: CraftsmanEntity? = null,
    onDismiss: () -> Unit,
    onChangePassword: (String) -> Unit,
    onLogout: () -> Unit,
    onResetCraftsman: () -> Unit,
    onSaveProfile: (CraftsmanProfileEdit) -> Unit,
    onToggleRequestNotifications: (Boolean) -> Unit,
    onToggleCraftsmanAvailability: (Boolean) -> Unit,
    onToggleCraftsmanNotifications: (Boolean) -> Unit,
    onUpdateNotificationInterval: (Int) -> Unit,
    themeMode: String = "system",
    selectedLanguage: String = "ar",
    onThemeModeChange: (String) -> Unit = {},
    onLanguageChange: (String) -> Unit = {},
    proState: ProUiState? = null,
    onBuyProMonthly: () -> Unit = {},
    onBuyProAnnual: () -> Unit = {}
) {
    // A dialog, not an AlertDialog: AlertDialog centres a title over the
    // content and wraps everything in a 560dp-wide card, so the settings page
    // was a narrow column inside a fixed `height = 520.dp` box. On a short
    // screen the last section was clipped with no way to reach it, and on a
    // tall one the page showed a large empty gap above the Close button. The
    // window is now sized from the screen and the content scrolls between a
    // fixed header and a fixed action bar.
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .fillMaxHeight(0.92f)
                    .imePadding(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp
            ) {
                Column(modifier = Modifier.fillMaxHeight()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = Localization.settingsTitle(language),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = Localization.settingsClose(language)
                        )
                    }
                }
                HorizontalDivider()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    AppearanceSection(
                        themeMode = themeMode,
                        selectedLanguage = selectedLanguage,
                        language = language,
                        onThemeModeChange = onThemeModeChange,
                        onLanguageChange = onLanguageChange
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                    if (currentUser != null) {
                        AccountSection(
                            currentUser = currentUser,
                            isUpdatingPassword = isUpdatingPassword,
                            passwordResult = passwordResult,
                            onChangePassword = onChangePassword,
                            onLogout = onLogout,
                            language = language
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                    }
                    NotificationSection(
                        requestNotificationsEnabled = requestNotificationsEnabled,
                        notificationIntervalSeconds = notificationIntervalSeconds,
                        craftsmenNotificationEnabled = craftsmenNotificationEnabled,
                        onToggleRequestNotifications = onToggleRequestNotifications,
                        onToggleCraftsmanNotifications = onToggleCraftsmanNotifications,
                        onUpdateNotificationInterval = onUpdateNotificationInterval,
                        language = language
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                    if (isCraftsman) {
                        if (proState != null) {
                            ProSection(
                                proState = proState,
                                language = language,
                                onBuyMonthly = onBuyProMonthly,
                                onBuyAnnual = onBuyProAnnual
                            )
                            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                        }
                        CraftsmanSection(
                            isAvailable = isCraftsmanAvailable,
                            craftsmenNotificationEnabled = craftsmenNotificationEnabled,
                            currentCraftsman = currentCraftsman,
                            onSaveProfile = onSaveProfile,
                            onToggleAvailability = onToggleCraftsmanAvailability,
                            onResetCraftsman = onResetCraftsman,
                            language = language,
                        )
                    } else {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Text(
                                text = Localization.craftsmanClientHint(language),
                                modifier = Modifier.padding(16.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                    ShareSection(language = language)
                }
                HorizontalDivider()
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Text(Localization.settingsClose(language))
                }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountSection(
    currentUser: UserEntity,
    isUpdatingPassword: Boolean,
    passwordResult: String?,
    language: AppLanguage,
    onChangePassword: (String) -> Unit,
    onLogout: () -> Unit
) {
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current

    SectionHeader(icon = Icons.Default.Password, title = Localization.accountSectionTitle(language))
    Text(
        text = Localization.accountInfoLine(language, currentUser.fullName, currentUser.email),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface
    )
    Spacer(modifier = Modifier.height(12.dp))

    OutlinedTextField(
        value = newPassword,
        onValueChange = { newPassword = it; passwordError = null },
        label = { Text(Localization.newPasswordLabel(language)) },
        placeholder = { Text(Localization.newPasswordPlaceholder(language)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedTextField(
        value = confirmPassword,
        onValueChange = { confirmPassword = it; passwordError = null },
        label = { Text(Localization.confirmPasswordLabel(language)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth()
    )

    val resultText = passwordResult ?: passwordError

    if (resultText != null) {
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (passwordResult == Localization.Ui.text("password_changed_ok", language)) Icons.Default.CheckCircle else Icons.Default.Close,
                contentDescription = null,
                tint = if (passwordResult == Localization.Ui.text("password_changed_ok", language))
                    MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error,
                modifier = Modifier.width(18.dp).height(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = resultText,
                color = if (passwordResult == Localization.Ui.text("password_changed_ok", language))
                    MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }

    Spacer(modifier = Modifier.height(12.dp))
    Button(
        onClick = {
            when {
                newPassword.length < PASSWORD_MIN_LENGTH -> {
                    passwordError = Localization.passwordTooShortError(language)
                }
                newPassword != confirmPassword -> {
                    passwordError = Localization.passwordMismatchError(language)
                }
                else -> {
                    passwordError = null
                    onChangePassword(newPassword)
                    newPassword = ""
                    confirmPassword = ""
                }
            }
        },
        enabled = !isUpdatingPassword,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (isUpdatingPassword) {
            Text(Localization.changePasswordUpdating(language))
        } else {
            Icon(Icons.Default.Lock, contentDescription = null)
            Spacer(modifier = Modifier.width(6.dp))
            Text(Localization.changePasswordButton(language))
        }
    }

    Spacer(modifier = Modifier.height(12.dp))
    OutlinedButton(
        onClick = onLogout,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.error
        )
    ) {
        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
        Spacer(modifier = Modifier.width(6.dp))
        Text(Localization.logoutCaption(language))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationSection(
    requestNotificationsEnabled: Boolean,
    notificationIntervalSeconds: Int,
    craftsmenNotificationEnabled: Boolean,
    onToggleRequestNotifications: (Boolean) -> Unit,
    onToggleCraftsmanNotifications: (Boolean) -> Unit,
    onUpdateNotificationInterval: (Int) -> Unit,
    language: AppLanguage,
) {
    var expanded by remember { mutableStateOf(false) }
    val intervals = listOf(15, 30, 60)

    SectionHeader(icon = Icons.Default.Notifications, title = Localization.notificationsSectionTitle(language))
    ToggleRow(
        title = Localization.requestNotificationsTitle(language),
        description = Localization.requestNotificationsDescription(language),
        checked = requestNotificationsEnabled,
        onCheckedChange = onToggleRequestNotifications
    )
    Spacer(modifier = Modifier.height(8.dp))
    if (requestNotificationsEnabled) {
        Text(
            text = Localization.refreshIntervalLabel(language),
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(modifier = Modifier.height(4.dp))
        ExposedDropdownMenuBox(
            expanded = expanded,
            onExpandedChange = { expanded = it },
            modifier = Modifier.fillMaxWidth()
        ) {
            TextField(
                value = Localization.refreshIntervalValue(language, notificationIntervalSeconds),
                onValueChange = {},
                readOnly = true,
                modifier = Modifier
                    .menuAnchor()
                    .fillMaxWidth(),
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                colors = ExposedDropdownMenuDefaults.textFieldColors(),
                textStyle = MaterialTheme.typography.bodyMedium
            )
            ExposedDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                intervals.forEach { seconds ->
                    DropdownMenuItem(
                        text = {
                            Text(Localization.refreshIntervalOption(language, seconds))
                        },
                        onClick = {
                            onUpdateNotificationInterval(seconds)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    ToggleRow(
        title = Localization.craftsmanNotificationsTitle(language),
        description = Localization.craftsmanNotificationsDescription(language),
        checked = craftsmenNotificationEnabled,
        onCheckedChange = onToggleCraftsmanNotifications
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CraftsmanSection(
    isAvailable: Boolean,
    craftsmenNotificationEnabled: Boolean,
    currentCraftsman: CraftsmanEntity?,
    onSaveProfile: (CraftsmanProfileEdit) -> Unit,
    onToggleAvailability: (Boolean) -> Unit,
    onResetCraftsman: () -> Unit,
    language: AppLanguage,
) {
    // The form opens on what the craftsman already has. It used to start
    // blank with the wilaya hard-coded to 16, so editing one field silently
    // relocated a craftsman from Ouargla to Algiers, and an emptied field
    // restored its old value because the ViewModel read blank as "unchanged".
    val initial = remember(currentCraftsman?.id) {
        CraftsmanProfileEdit.initial(currentCraftsman)
    }
    var name by remember(initial) { mutableStateOf(initial.name) }
    var phone by remember(initial) { mutableStateOf(initial.phone) }
    var wilayaCode by remember(initial) { mutableStateOf(initial.wilayaCode) }
    var commune by remember(initial) { mutableStateOf(initial.commune) }
    var description by remember(initial) { mutableStateOf(initial.description) }
    var wilayaExpanded by remember { mutableStateOf(false) }

    SectionHeader(icon = Icons.Default.Person, title = Localization.craftsmanSectionTitle(language))
    ToggleRow(
        title = Localization.availabilityToggleTitle(language),
        description = Localization.availabilityToggleDescription(language),
        checked = isAvailable,
        onCheckedChange = onToggleAvailability
    )
    Spacer(modifier = Modifier.height(12.dp))

    Text(
        text = Localization.editProfileHint(language),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(8.dp))

    OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text(Localization.professionalNameLabel(language)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedTextField(
        value = phone,
        onValueChange = { phone = it },
        label = { Text(Localization.phoneFieldLabel(language)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(modifier = Modifier.height(8.dp))

    // Stacked, not side by side: two fields sharing one row left the wilaya
    // name and the commune label truncated on a 360dp phone, and the floating
    // labels collided as soon as the value was longer than a few characters.
    ExposedDropdownMenuBox(
        expanded = wilayaExpanded,
        onExpandedChange = { wilayaExpanded = it },
        modifier = Modifier.fillMaxWidth()
    ) {
        TextField(
            value = AlgeriaWilayas.nameForCode(wilayaCode, language),
            onValueChange = {},
            readOnly = true,
            label = { Text(Localization.wilayaFieldLabel(language)) },
            modifier = Modifier
                .menuAnchor()
                .fillMaxWidth(),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = wilayaExpanded) },
            colors = ExposedDropdownMenuDefaults.textFieldColors(),
            textStyle = MaterialTheme.typography.bodyMedium
        )
        ExposedDropdownMenu(
            expanded = wilayaExpanded,
            onDismissRequest = { wilayaExpanded = false }
        ) {
            // Driven by the list itself: the list holds 69 wilayas, and an
            // old hard-coded range of 1..58 silently hid eleven of them.
            AlgeriaWilayas.list.forEach { wilaya ->
                DropdownMenuItem(
                    text = { Text(AlgeriaWilayas.getNameForLanguage(wilaya, language)) },
                    onClick = {
                        wilayaCode = wilaya.code
                        wilayaExpanded = false
                    }
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedTextField(
        value = commune,
        onValueChange = { commune = it },
        label = { Text(Localization.communeFieldLabel(language)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedTextField(
        value = description,
        onValueChange = { description = it },
        label = { Text(Localization.professionalDescriptionLabel(language)) },
        // minLines instead of a fixed height: at a large font scale the 70dp
        // box cut the third line in half.
        minLines = 3,
        maxLines = 6,
        modifier = Modifier.fillMaxWidth()
    )

    Spacer(modifier = Modifier.height(12.dp))
    Button(
        onClick = {
            // The payload used to be a `|`-joined string that the ViewModel
            // split and silently dropped when the count was not six. A
            // description containing a pipe lost the edit while the dialog
            // still announced success. A typed value object carries the same
            // information with no delimiter to collide with.
            onSaveProfile(
                CraftsmanProfileEdit(
                    name = name,
                    phone = phone,
                    wilayaCode = wilayaCode,
                    commune = commune,
                    description = description
                )
            )
            // No success message here: the ViewModel owns the outcome and
            // reports it once the local write and the server upload are done.
            // Announcing "Saved successfully" before the write was the defect.
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(Icons.Default.Edit, contentDescription = null)
        Spacer(modifier = Modifier.width(6.dp))
        Text(Localization.saveEditsButton(language))
    }
    Spacer(modifier = Modifier.height(12.dp))
    OutlinedButton(
        onClick = onResetCraftsman,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.error
        )
    ) {
                Icon(Icons.Default.DeleteForever, contentDescription = null)
        Spacer(modifier = Modifier.width(6.dp))
        Text(Localization.resetCraftsmanButton(language))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceSection(
    themeMode: String,
    selectedLanguage: String,
    language: AppLanguage,
    onThemeModeChange: (String) -> Unit,
    onLanguageChange: (String) -> Unit
) {
    var themeExpanded by remember { mutableStateOf(false) }
    var langExpanded by remember { mutableStateOf(false) }
    val themes = listOf("system", "light", "dark")
    val langs = listOf("ar", "fr", "en")

    SectionHeader(icon = Icons.Default.Edit, title = Localization.appearanceSectionTitle(language))

    // Label above the field, field full width. Side by side, the label and the
    // read-only field split the row in half: "اتبع النظام" was truncated in the
    // field and the tappable area was tiny on a 360dp phone.
    Text(
        text = Localization.themeLabel(language),
        style = MaterialTheme.typography.bodyMedium
    )
    Spacer(modifier = Modifier.height(4.dp))
    ExposedDropdownMenuBox(
        expanded = themeExpanded,
        onExpandedChange = { themeExpanded = it },
        modifier = Modifier.fillMaxWidth()
    ) {
        TextField(
            value = when (themeMode) {
                "light" -> Localization.themeLight(language)
                "dark" -> Localization.themeDark(language)
                else -> Localization.themeSystem(language)
            },
            onValueChange = {},
            readOnly = true,
            modifier = Modifier
                .menuAnchor()
                .fillMaxWidth(),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = themeExpanded) },
            colors = ExposedDropdownMenuDefaults.textFieldColors(),
            textStyle = MaterialTheme.typography.bodyMedium
        )
        ExposedDropdownMenu(
            expanded = themeExpanded,
            onDismissRequest = { themeExpanded = false }
        ) {
            DropdownMenuItem(
                text = { Text(Localization.themeSystem(language)) },
                onClick = { onThemeModeChange("system"); themeExpanded = false }
            )
            DropdownMenuItem(
                text = { Text(Localization.themeLight(language)) },
                onClick = { onThemeModeChange("light"); themeExpanded = false }
            )
            DropdownMenuItem(
                text = { Text(Localization.themeDark(language)) },
                onClick = { onThemeModeChange("dark"); themeExpanded = false }
            )
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = Localization.languageLabel(language),
        style = MaterialTheme.typography.bodyMedium
    )
    Spacer(modifier = Modifier.height(4.dp))
    ExposedDropdownMenuBox(
        expanded = langExpanded,
        onExpandedChange = { langExpanded = it },
        modifier = Modifier.fillMaxWidth()
    ) {
        TextField(
            value = langs.firstOrNull { it == selectedLanguage }?.let { AppLanguage.entries.firstOrNull { l -> l.code == it }?.nativeName } ?: language.nativeName,
            onValueChange = {},
            readOnly = true,
            modifier = Modifier
                .menuAnchor()
                .fillMaxWidth(),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = langExpanded) },
            colors = ExposedDropdownMenuDefaults.textFieldColors(),
            textStyle = MaterialTheme.typography.bodyMedium
        )
        ExposedDropdownMenu(
            expanded = langExpanded,
            onDismissRequest = { langExpanded = false }
        ) {
            langs.forEach { code ->
                val lang = AppLanguage.entries.firstOrNull { it.code == code }
                DropdownMenuItem(
                    text = { Text(lang?.nativeName ?: code) },
                    onClick = { onLanguageChange(code); langExpanded = false }
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = Localization.languageChangeHint(language),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SectionHeader(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun ToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Start
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** Localized billing error line, shared by the Pro section and the advertise dialog. */
internal fun proErrorText(error: ProError, language: AppLanguage): String {
    val key = when (error) {
        ProError.BILLING_UNAVAILABLE -> "pro_error_billing"
        ProError.PURCHASE_FAILED -> "pro_error_purchase"
        ProError.VERIFY_FAILED -> "pro_error_verify"
        ProError.PRODUCTS_UNAVAILABLE -> "pro_error_products"
    }
    return Localization.Ui.text(key, language)
}

/** Formats an ISO-8601 timestamp from the subscriptions table as a short date (yyyy-MM-dd). */
private fun proExpiryDate(expiresAt: String?): String? =
    expiresAt?.takeIf { it.length >= 10 }?.take(10)

/**
 * Herafi Pro upsell / entitlement card for craftsmen. No local acknowledge:
 * purchases are verified server-side (Edge Function) before this flips to the
 * active state.
 */
@Composable
private fun ShareSection(language: AppLanguage) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val playUrl =
        "https://play.google.com/store/apps/details?id=com.aistudio.algeriacraftsmen.dzmprq"
    val qr = remember(playUrl) { qrBitmapOrNull(playUrl) }
    SectionHeader(
        icon = Icons.Default.Share,
        title = Localization.Ui.text("settings_share_title", language)
    )
    Spacer(modifier = Modifier.height(8.dp))
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (qr != null) {
                Image(
                    bitmap = qr,
                    contentDescription = Localization.Ui.text("settings_share_title", language),
                    modifier = Modifier.size(180.dp).testTag("settings_qr")
                )
                Spacer(modifier = Modifier.height(12.dp))
            }
            Text(
                text = playUrl,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("settings_store_link")
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = {
                    clipboard.setText(AnnotatedString(playUrl))
                    Toast.makeText(
                        context,
                        Localization.Ui.text("settings_copied", language),
                        Toast.LENGTH_SHORT
                    ).show()
                },
                modifier = Modifier.testTag("settings_copy_link")
            ) {
                Text(Localization.Ui.text("settings_copy_link", language))
            }
        }
    }
}

private fun qrBitmapOrNull(url: String): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
    val size = 512
    val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, size, size)
    val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.RGB_565)
    for (x in 0 until size) {
        for (y in 0 until size) {
            bmp.setPixel(
                x, y,
                if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            )
        }
    }
    bmp.asImageBitmap()
}.getOrNull()

@Composable
private fun ProSection(
    proState: ProUiState,
    language: AppLanguage,
    onBuyMonthly: () -> Unit,
    onBuyAnnual: () -> Unit
) {
    SectionHeader(icon = Icons.Default.CheckCircle, title = Localization.Ui.text("pro_section_title", language))

    if (proState.loading) {
        Text(
            text = Localization.Ui.text("pro_loading", language),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }

    val expiry = proExpiryDate(proState.expiresAt)
    val statusText = when {
        proState.active && expiry != null && proState.autoRenew ->
            Localization.Ui.text("pro_status_active", language, "date" to expiry)
        proState.active && expiry != null ->
            Localization.Ui.text("pro_status_active_no_renew", language, "date" to expiry)
        proState.active -> Localization.Ui.text("pro_status_active", language, "date" to (expiry ?: ""))
        else -> Localization.Ui.text("pro_status_free", language)
    }

    Text(
        text = statusText,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color = if (proState.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = Localization.Ui.text("pro_benefits", language),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    if (!proState.active) {
        Spacer(modifier = Modifier.height(12.dp))
        Button(
            onClick = onBuyAnnual,
            enabled = !proState.purchasing && proState.productsAvailable,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(Localization.Ui.text("pro_annual_button", language))
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = onBuyMonthly,
            enabled = !proState.purchasing && proState.productsAvailable,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(Localization.Ui.text("pro_monthly_button", language))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = Localization.Ui.text("pro_note_play", language),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    proState.error?.let { error ->
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = proErrorText(error, language),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
    }
}
