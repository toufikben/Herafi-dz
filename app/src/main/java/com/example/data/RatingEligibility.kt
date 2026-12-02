package com.example.data

import com.example.data.db.ServiceRequestEntity

/**
 * Which completed requests may still be reviewed by the signed-in user.
 *
 * Kept out of the ViewModel so the rule is testable without a database: the
 * server allows exactly one review per (request, reviewer), so a request that
 * already carries one must never be offered again, and an unfinished request
 * must never be offered at all.
 */
object RatingEligibility {

    /**
     * @param requests every request the user can see on this device
     * @param craftsmanId the craftsman whose profile is open, local or `remote_` id
     * @param alreadyRated request ids this user already reviewed, in either direction
     */
    fun completedRequestsFor(
        requests: List<ServiceRequestEntity>,
        craftsmanId: String,
        alreadyRated: Set<String>
    ): List<ServiceRequestEntity> {
        val remoteCraftsmanId = craftsmanId.removePrefix("remote_")
        return requests.filter { request ->
            request.status == ServiceRequestEntity.STATUS_COMPLETED &&
                (request.craftsmanId == craftsmanId || request.craftsmanId == remoteCraftsmanId) &&
                (request.remoteId ?: request.id) !in alreadyRated
        }
    }
}
