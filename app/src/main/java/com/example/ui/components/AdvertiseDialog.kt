package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.billing.ProUiState
import com.example.data.model.AppLanguage
import com.example.ui.Localization
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.NavyPrimary
import com.example.ui.theme.WhatsAppGreen

/**
 * "Advertise here": the page a craftsman reaches from the sponsored tab.
 *
 * Two ways to buy the same 7-day placement: instantly with Play Billing
 * (verified server-side by the verify-play-purchase Edge Function, which
 * grants the sponsored listing), or manually through a WhatsApp/Telegram
 * conversation with the operator. Nothing leaves the device until the buyer
 * presses either.
 */
@Composable
fun AdvertiseDialog(
    language: AppLanguage,
    onDismiss: () -> Unit,
    /** Digits only, with country code, e.g. 213555123456. */
    whatsappNumber: String = "",
    /** Operator mailbox shown when Play payment cannot be used. */
    email: String = "",
    telegramUser: String = "",
    /** Live billing state when the in-app boost purchase is wired; null hides the section. */
    boostState: ProUiState? = null,
    onBuyBoostNational: () -> Unit = {},
    onBuyBoostWilaya: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val message = advertiseMessage(language)

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("advertise_dialog"),
        icon = {
            Icon(
                imageVector = Icons.Default.Campaign,
                contentDescription = null,
                tint = GoldAccent,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = Localization.vipAdvertiseButton(language),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = Localization.vipIntro(language),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (boostState != null) {
                    Text(
                        text = Localization.Ui.text("boost_section_title", language),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    )
                    Button(
                        onClick = onBuyBoostNational,
                        enabled = boostState.boostsAvailable && !boostState.purchasing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(Localization.Ui.text("boost_national_button", language))
                    }
                    OutlinedButton(
                        onClick = onBuyBoostWilaya,
                        enabled = boostState.boostsAvailable && !boostState.purchasing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(Localization.Ui.text("boost_wilaya_button", language))
                    }
                    Text(
                        text = Localization.Ui.text("boost_note_play", language),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    boostState.error?.let { error ->
                        Text(
                            text = proErrorText(error, language),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = NavyPrimary.copy(alpha = 0.06f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = Localization.advertiseWhatToSend(language),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        for (line in Localization.advertiseChecklist(language)) {
                            Text(
                                text = "• $line",
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Text(
                    text = Localization.advertiseNoPaymentNote(language),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (whatsappNumber.isNotBlank()) {
                    Button(
                        onClick = {
                            val url = "https://wa.me/$whatsappNumber?text=" +
                                Uri.encode(message)
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen),
                        modifier = Modifier.testTag("advertise_whatsapp_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Chat,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("WhatsApp", fontSize = 12.sp)
                    }
                }
                if (email.isNotBlank()) {
                    if (whatsappNumber.isNotBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val intent = Intent(Intent.ACTION_SENDTO).apply {
                                    data = Uri.parse("mailto:$email")
                                    putExtra(Intent.EXTRA_SUBJECT, "طلب إعلان مميز — Herafi DZ")
                                    putExtra(Intent.EXTRA_TEXT, message)
                                }
                                context.startActivity(intent)
                            }
                        },
                        modifier = Modifier.testTag("advertise_email_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Email,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Email", fontSize = 12.sp)
                    }
                }
                if (telegramUser.isNotBlank()) {
                    Spacer(modifier = Modifier.width(6.dp))
                    OutlinedButton(
                        onClick = {
                            val url = "https://t.me/$telegramUser"
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        },
                        modifier = Modifier.testTag("advertise_telegram_button")
                    ) {
                        Text("Telegram", fontSize = 12.sp)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(Localization.cancel(language))
            }
        }
    )
}

/**
 * The message the buyer sends.
 *
 * Written as a filled-in template rather than a blank page: an operator who
 * receives "أريد إعلان" and nothing else has to ask four questions before he can
 * quote, and most people never answer them.
 */
private fun advertiseMessage(language: AppLanguage): String = when (language) {
    AppLanguage.AR ->
        "السلام عليكم، أريد إعلاناً مميزاً في تطبيق حرفي.\n\n" +
            "الاسم: \n" +
            "الهاتف: \n" +
            "الولاية: \n" +
            "التخصص: \n" +
            "نوع الإعلان (وطني/ولائي): \n" +
            "المدة المطلوبة: \n" +
            "ملاحظات: "
    AppLanguage.FR ->
        "Bonjour, je souhaite une annonce en vedette sur Herafi.\n\n" +
            "Nom : \n" +
            "Téléphone : \n" +
            "Wilaya : \n" +
            "Métier : \n" +
            "Type d'annonce (national/wilaya) : \n" +
            "Durée souhaitée : \n" +
            "Remarques : "
    AppLanguage.EN ->
        "Hello, I would like a featured listing on Herafi.\n\n" +
            "Name: \n" +
            "Phone: \n" +
            "Wilaya: \n" +
            "Trade: \n" +
            "Listing type (national/wilaya): \n" +
            "Desired duration: \n" +
            "Notes: "
}
