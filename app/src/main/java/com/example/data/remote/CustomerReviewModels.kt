package com.example.data.remote

import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class CreateCustomerReviewBody(
    val id: String,
    val request_id: String,
    val customer_id: String,
    val craftsman_id: String,
    val reviewer_id: String,
    val score: Double,
    val clarity: Double? = null,
    val punctuality: Double? = null,
    val payment_reliability: Double? = null,
    val respect: Double? = null,
    val comment: String,
    val tags: List<String> = emptyList(),
    val is_verified: Boolean = true
)

@JsonClass(generateAdapter = true)
data class RemoteCustomerReview(
    val id: String,
    val request_id: String,
    val customer_id: String,
    val craftsman_id: String,
    val reviewer_id: String,
    val score: Double,
    val clarity: Double? = null,
    val punctuality: Double? = null,
    val payment_reliability: Double? = null,
    val respect: Double? = null,
    val comment: String,
    val tags: List<String>? = null,
    val is_verified: Boolean = true,
    val created_at: String
)
