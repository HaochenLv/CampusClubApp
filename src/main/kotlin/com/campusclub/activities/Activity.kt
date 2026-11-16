package com.campusclub.activities

import kotlinx.serialization.Serializable
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

@Serializable
enum class ReviewStatus { DRAFT, PENDING_REVIEW, CHANGES_REQUESTED, REJECTED, APPROVED }

@Serializable
enum class ReviewOutcome { APPROVE, REQUEST_CHANGES, REJECT }

@Serializable
data class ActivityDetails(
    val title: String,
    val description: String,
    val location: String,
    val capacity: Int,
    val registrationOpensAt: String,
    val registrationClosesAt: String,
    val startsAt: String,
    val endsAt: String,
    val requirements: String = "",
) {
    fun validated(): ActivityDetails {
        if (title.trim().length !in 1..120 || description.trim().length !in 1..5000 ||
            location.trim().length !in 1..200 || requirements.length > 2000 || capacity !in 1..10000) {
            throw ActivityException(ActivityFailure.INVALID_INPUT, "Provide a title (1-120 characters), description (1-5000), location (1-200), capacity (1-10000), and requirements of at most 2000 characters.")
        }
        try {
            val opens = OffsetDateTime.parse(registrationOpensAt).toInstant()
            val closes = OffsetDateTime.parse(registrationClosesAt).toInstant()
            val start = OffsetDateTime.parse(startsAt).toInstant()
            val end = OffsetDateTime.parse(endsAt).toInstant()
            if (!(opens < closes && closes < start && start < end)) {
                throw ActivityException(ActivityFailure.INVALID_INPUT, "Times must follow: registration opens < registration closes < activity starts < activity ends.")
            }
            // Store UTC instants; browsers display them in their own local timezone.
            return copy(title = title.trim(), description = description.trim(), location = location.trim(),
                requirements = requirements.trim(), registrationOpensAt = opens.toString(),
                registrationClosesAt = closes.toString(), startsAt = start.toString(), endsAt = end.toString())
        } catch (_: DateTimeParseException) {
            throw ActivityException(ActivityFailure.INVALID_INPUT, "Dates must include a timezone, for example 2026-11-01T09:00:00+08:00.")
        }
    }
}

@Serializable
data class CreateActivityRequest(val clubId: Long, val details: ActivityDetails)
@Serializable
data class UpdateDraftRequest(val versionId: Long, val revision: Int, val details: ActivityDetails)
@Serializable
data class SubmitActivityRequest(val versionId: Long, val revision: Int)
@Serializable
data class ReviewRequest(val decision: ReviewOutcome, val comment: String = "")
@Serializable
data class ReviewDecision(val reviewerId: Long, val decision: ReviewOutcome, val comment: String, val reviewedAt: String)
@Serializable
data class ActivityVersion(
    val id: Long, val versionNumber: Int, val revision: Int, val status: ReviewStatus,
    val details: ActivityDetails, val createdBy: Long, val createdAt: String,
    val submittedAt: String?, val review: ReviewDecision?,
)
@Serializable
data class ActivityWorkspace(val id: Long, val clubId: Long, val clubName: String, val versions: List<ActivityVersion>)
@Serializable
data class PublishedActivity(val id: Long, val clubId: Long, val clubName: String, val versionId: Long, val details: ActivityDetails)
@Serializable
data class PendingReview(val activityId: Long, val clubId: Long, val clubName: String, val version: ActivityVersion)

enum class ActivityFailure { INVALID_INPUT, UNAUTHENTICATED, FORBIDDEN, NOT_FOUND, CONFLICT }
class ActivityException(val reason: ActivityFailure, message: String) : RuntimeException(message)
