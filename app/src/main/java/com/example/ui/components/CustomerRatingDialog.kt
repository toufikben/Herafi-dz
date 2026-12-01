package com.example.ui.components

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.example.data.db.ServiceRequestEntity
import com.example.data.model.AppLanguage
import com.example.ui.Localization
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.RatingStarGold

/**
 * Craftsman -> customer review (P2-13). Only reachable from a completed request,
 * which is what makes the review verified on the server.
 */
@Composable
fun CustomerRatingDialog(
    request: ServiceRequestEntity,
    language: AppLanguage,
    onDismiss: () -> Unit,
    onSubmit: (
        scoreTen: Double,
        clarity: Double,
        punctuality: Double,
        paymentReliability: Double,
        respect: Double,
        comment: String
    ) -> Unit
) {
    var scoreTen by remember { mutableDoubleStateOf(9.0) }
    var clarity by remember { mutableDoubleStateOf(9.0) }
    var punctuality by remember { mutableDoubleStateOf(9.0) }
    var paymentReliability by remember { mutableDoubleStateOf(9.0) }
    var respect by remember { mutableDoubleStateOf(9.0) }
    var comment by remember { mutableStateOf("") }

    val customerName = request.customerDisplayName
        ?: Localization.Ui.text("customer_label", language)

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("customer_rating_dialog_card")
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = Localization.Ui.text("customer_review_title", language),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = customerName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(16.dp))

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = GoldAccent.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Text(
                            text = Localization.scoreLabel(language),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${String.format("%.1f", scoreTen)} / 10",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = GoldAccent
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 6.dp)
                        ) {
                            (1..5).forEach { starIndex ->
                                val isFilled = scoreTen >= starIndex * 2.0 - 1.0
                                Icon(
                                    imageVector = if (isFilled) Icons.Default.Star else Icons.Default.StarBorder,
                                    contentDescription = "Star $starIndex",
                                    tint = RatingStarGold,
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clickable { scoreTen = starIndex * 2.0 }
                                        .testTag("customer_star_$starIndex")
                                )
                            }
                        }
                        Slider(
                            value = scoreTen.toFloat(),
                            onValueChange = { scoreTen = Math.round(it * 2.0) / 2.0 },
                            valueRange = 1f..10f,
                            steps = 17,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                AspectSlider(
                    label = Localization.Ui.text("clarity_label", language),
                    value = clarity,
                    onValueChange = { clarity = it }
                )
                AspectSlider(
                    label = Localization.punctualityLabel(language),
                    value = punctuality,
                    onValueChange = { punctuality = it }
                )
                AspectSlider(
                    label = Localization.Ui.text("payment_reliability_label", language),
                    value = paymentReliability,
                    onValueChange = { paymentReliability = it }
                )
                AspectSlider(
                    label = Localization.Ui.text("respect_label", language),
                    value = respect,
                    onValueChange = { respect = it }
                )

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it },
                    label = { Text(Localization.commentLabel(language)) },
                    minLines = 3,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("customer_review_comment_input")
                )

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(Localization.cancel(language))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onSubmit(
                                scoreTen,
                                clarity,
                                punctuality,
                                paymentReliability,
                                respect,
                                comment
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = GoldAccent),
                        modifier = Modifier.testTag("submit_customer_rating_button")
                    ) {
                        Text(
                            text = Localization.submit(language),
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AspectSlider(
    label: String,
    value: Double,
    onValueChange: (Double) -> Unit
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(Math.round(it * 2.0) / 2.0) },
            valueRange = 1f..10f,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "${String.format("%.1f", value)}/10",
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp
        )
    }
}
