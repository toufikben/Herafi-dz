package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.db.SponsoredListingEntity
import com.example.data.model.AppLanguage
import com.example.data.model.TradeCategories
import com.example.ui.Localization
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.NavyPrimary
import com.example.ui.theme.RatingStarGold
import com.example.ui.theme.WhatsAppGreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The fourth tab: paid placements.
 *
 * Three things this page is careful about, because a page that sells rank is one
 * step away from selling trust:
 *
 *  - the header says, in every language, that this slot is advertising space and
 *    not a rating. A customer who does not know that would read "at the top" as
 *    "the best";
 *  - the badge on a card is the craftsman's own `isVerified`, copied from the
 *    craftsman row, never from the placement. Paying does not verify anyone;
 *  - the tab never shows a price and never takes a payment. "Advertise here"
 *    opens the pre-login page that explains the placement and hands the buyer a
 *    WhatsApp/Telegram conversation, because the app is a broker and the money
 *    changes hands outside it.
 */
@Composable
fun SponsoredScreen(
    listings: List<SponsoredListingEntity>,
    language: AppLanguage,
    onOpenCraftsman: (String) -> Unit,
    onAdvertise: () -> Unit,
    onRefresh: () -> Unit,
    /** Operator queue (030); empty for everyone else. */
    pendingRequests: List<com.example.data.remote.RemoteAdRequest> = emptyList(),
    isOperator: Boolean = false,
    onApproveRequest: (String) -> Unit = {},
    onRejectRequest: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    // Placements change daily, not by the second: one pull when the tab first
    // opens is enough, and the periodic sync keeps it current afterwards.
    LaunchedEffect(Unit) { onRefresh() }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("vip_screen"),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "vip_header") {
            VipHeader(language = language)
        }

        if (isOperator && pendingRequests.isNotEmpty()) {
            item(key = "admin_ad_title") {
                Text(
                    text = Localization.Ui.text("ad_admin_title", language),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("admin_ad_requests")
                )
            }
            items(pendingRequests, key = { "adreq_" + it.id }) { req ->
                AdminAdRequestCard(
                    request = req,
                    language = language,
                    onApprove = { onApproveRequest(req.id) },
                    onReject = { onRejectRequest(req.id) }
                )
            }
        }

        if (listings.isEmpty()) {
            item(key = "vip_empty") {
                EmptyVipCard(language = language, onAdvertise = onAdvertise)
            }
        } else {
            items(listings, key = { it.id }) { listing ->
                SponsoredCard(
                    listing = listing,
                    language = language,
                    onOpen = { onOpenCraftsman("remote_${listing.craftsmanId}") }
                )
            }

            // Only below real listings. While the list is empty the card above
            // already carries the call to action, and showing it twice, once as
            // a button and once as a bare text link, was the thing the device
            // walk exposed.
            item(key = "vip_footer") {
                AdvertiseFooter(language = language, onAdvertise = onAdvertise)
            }
        }
    }
}

@Composable
private fun VipHeader(language: AppLanguage) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = NavyPrimary,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Campaign,
                    contentDescription = null,
                    tint = GoldAccent,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = Localization.vipHeader(language),
                    color = androidx.compose.ui.graphics.Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            // Said plainly, in the page itself: this is a paid slot.
            Text(
                text = Localization.vipIntro(language),
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }
    }
}

@Composable
private fun EmptyVipCard(language: AppLanguage, onAdvertise: () -> Unit) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = Localization.vipEmpty(language),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onAdvertise,
                colors = ButtonDefaults.buttonColors(containerColor = GoldAccent),
                modifier = Modifier.testTag("vip_advertise_empty_button")
            ) {
                Text(Localization.vipAdvertiseButton(language))
            }
        }
    }
}

@Composable
private fun SponsoredCard(
    listing: SponsoredListingEntity,
    language: AppLanguage,
    onOpen: () -> Unit
) {
    val isNational = listing.tier == SponsoredListingEntity.TIER_NATIONAL
    val accent = if (isNational) GoldAccent else NavyPrimary

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("vip_card_${listing.id}")
            .clickable { onOpen() }
    ) {
        Column {
            // A colour band, not a badge: the tier should read at a glance
            // without competing with the verification badge below.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(accent, accent.copy(alpha = 0.35f))
                        )
                    )
            )
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TierChip(text = Localization.vipNationalBadge(language), color = accent, visible = isNational)
                    TierChip(
                        text = Localization.vipWilayaBadge(language),
                        color = accent,
                        visible = !isNational
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = listing.craftsmanName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (listing.isVerified) {
                        // Server-owned. A paid slot never sets this.
                        Icon(
                            imageVector = Icons.Default.Verified,
                            contentDescription = Localization.verifiedBadge(language),
                            tint = GoldAccent,
                            modifier = Modifier
                                .size(18.dp)
                                .testTag("vip_verified_${listing.id}")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = categoryLabel(listing.categoryKey, language) +
                        " • " + wilayaLabel(listing.craftsmanWilayaCode, language),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (listing.ratingCount > 0) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription = null,
                            tint = RatingStarGold,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = Localization.scoreOutOfTenFormat(listing.ratingScore) +
                                " (" + listing.ratingCount + ")",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                if (listing.description.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = listing.description,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = onOpen,
                        colors = ButtonDefaults.buttonColors(containerColor = accent),
                        modifier = Modifier.testTag("vip_open_${listing.id}")
                    ) {
                        Text(Localization.vipViewProfile(language), fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    val contact = listing.whatsapp.ifBlank { listing.phone }
                    if (contact.isNotBlank()) {
                        OutlinedButton(
                            onClick = { /* the call is placed by the host screen */ },
                            modifier = Modifier.testTag("vip_contact_${listing.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Phone,
                                contentDescription = null,
                                tint = WhatsAppGreen,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(contact, fontSize = 11.sp)
                        }
                    }
                }

                if (listing.endsAt > 0L) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = Localization.vipEndsOn(language, formatDate(listing.endsAt)),
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun TierChip(text: String, color: androidx.compose.ui.graphics.Color, visible: Boolean) {
    if (!visible) return
    Surface(shape = RoundedCornerShape(6.dp), color = color.copy(alpha = 0.15f)) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun AdvertiseFooter(language: AppLanguage, onAdvertise: () -> Unit) {
    Column(modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)) {
        TextButton(
            onClick = onAdvertise,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("vip_advertise_button")
        ) {
            Text(
                text = Localization.vipAdvertiseButton(language),
                color = GoldAccent,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

private fun categoryLabel(key: String, language: AppLanguage): String {
    val category = TradeCategories.getByKey(key)
    return when (language) {
        AppLanguage.AR -> category.nameAr
        AppLanguage.FR -> category.nameFr
        AppLanguage.EN -> category.nameEn
    }
}

private fun wilayaLabel(code: Int, language: AppLanguage): String =
    com.example.data.model.AlgeriaWilayas.list
        .firstOrNull { it.code == com.example.data.model.AlgeriaWilayas.normalizeCode(code) }
        ?.let { wilaya ->
            when (language) {
                AppLanguage.AR -> wilaya.nameAr
                AppLanguage.FR -> wilaya.nameFr
                AppLanguage.EN -> wilaya.nameEn
            }
        }
        ?: code.toString()

private fun formatDate(epochMillis: Long): String {
    val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    return formatter.format(Date(epochMillis))
}

/**
 * One pending ad request in the operator queue (030). Rendered only for the
 * operator; the server re-checks the email inside the approval RPCs, so this
 * card is a convenience, not the guard.
 */
@Composable
internal fun AdminAdRequestCard(
    request: com.example.data.remote.RemoteAdRequest,
    language: AppLanguage,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    val craftsman = request.craftsmen
    val tierText = if (request.tier == "national") {
        Localization.vipNationalBadge(language)
    } else {
        Localization.vipWilayaBadge(language)
    }
    val dateText = request.requested_at?.take(10)
        ?: request.created_at?.take(10)
        ?: ""
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_ad_request_${request.id}")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = craftsman?.name?.takeIf { it.isNotBlank() } ?: request.craftsman_id,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleSmall
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (dateText.isNotBlank()) "$tierText • $dateText" else tierText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onApprove,
                    modifier = Modifier.weight(1f).testTag("ad_approve_${request.id}")
                ) {
                    Text(Localization.Ui.text("ad_approve", language))
                }
                OutlinedButton(
                    onClick = onReject,
                    modifier = Modifier.weight(1f).testTag("ad_reject_${request.id}")
                ) {
                    Text(Localization.Ui.text("ad_reject", language))
                }
            }
        }
    }
}
