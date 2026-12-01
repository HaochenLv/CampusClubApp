package com.campusclub.activities

import kotlinx.serialization.Serializable
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

@Serializable
enum class ReviewStatus { DRAFT, PENDING_REVIEW, CHANGES_REQUESTED, REJECTED, APPROVED, INVALIDATED }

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
    fun validated(allowIncomplete: Boolean = false): ActivityDetails {
        val minimum = if (allowIncomplete) 0 else 1
        if (title.trim().length !in 1..120 || description.trim().length !in minimum..5000 ||
            location.trim().length !in minimum..200 || requirements.length > 2000 || capacity !in 1..10000) {
            throw ActivityException(ActivityFailure.INVALID_INPUT, "Check the title, description, location, capacity and participation requirements.")
        }
        try {
            fun time(value: String) = if (allowIncomplete && value.isBlank()) null else OffsetDateTime.parse(value).toInstant()
            val opens = time(registrationOpensAt)
            val closes = time(registrationClosesAt)
            val start = time(startsAt)
            val end = time(endsAt)
            if (listOfNotNull(opens, closes, start, end).zipWithNext().any { (a,b) -> !a.isBefore(b) }) {
                throw ActivityException(ActivityFailure.INVALID_INPUT, "Times must follow: registration opens < registration closes < activity starts < activity ends.")
            }
            return copy(title = title.trim(), description = description.trim(), location = location.trim(),
                requirements = requirements.trim(), registrationOpensAt = opens?.toString().orEmpty(),
                registrationClosesAt = closes?.toString().orEmpty(), startsAt = start?.toString().orEmpty(), endsAt = end?.toString().orEmpty())
        } catch (_: DateTimeParseException) {
            throw ActivityException(ActivityFailure.INVALID_INPUT, "Enter all required dates and times before submitting.")
        }
    }
}

@Serializable
data class CreateActivityRequest(val clubId: Long, val details: ActivityDetails, val allowIncomplete: Boolean = false)
@Serializable
data class UpdateDraftRequest(val versionId: Long, val revision: Int, val details: ActivityDetails, val allowIncomplete: Boolean = false)
@Serializable
data class SubmitActivityRequest(val versionId: Long, val revision: Int)
@Serializable
data class ReviewRequest(val decision: ReviewOutcome, val comment: String = "")
@Serializable
data class ReviewDecision(val reviewerId: Long, val decision: ReviewOutcome, val comment: String, val reviewedAt: String, val reviewerName: String)
@Serializable
data class ActivityVersion(
    val id: Long, val versionNumber: Int, val revision: Int, val status: ReviewStatus,
    val details: ActivityDetails, val createdBy: Long, val createdAt: String,
    val submittedAt: String?, val review: ReviewDecision?, val invalidReason: String? = null,
)
@Serializable
data class ActivityWorkspace(val id: Long, val clubId: Long, val clubName: String, val versions: List<ActivityVersion>,
    val publishedVersionId: Long? = null, val cancelReason: String? = null)
@Serializable
data class PublishedActivity(val id: Long, val clubId: Long, val clubName: String, val versionId: Long, val details: ActivityDetails)
@Serializable
data class PendingReview(val activityId: Long, val clubId: Long, val clubName: String, val version: ActivityVersion,
                         val previous: ActivityVersion? = null, val published: ActivityVersion? = null)

@Serializable
data class ReviewedSubmission(val activityId: Long, val clubName: String, val version: ActivityVersion)

@Serializable
data class CancelRequest(val title: String, val versionId: Long, val reason: String)
@Serializable
data class DeleteDraftRequest(val versionId: Long, val revision: Int)
@Serializable
data class RemoveActivityRequest(val versionId: Long, val revision: Int, val reason: String)
@Serializable
data class Participant(val name: String, val campusNumber: String)
@Serializable
data class Roster(val capacity: Int, val participants: List<Participant>)

enum class ActivityFailure { INVALID_INPUT, UNAUTHENTICATED, FORBIDDEN, NOT_FOUND, CANCELLED, CONFLICT }
class ActivityException(val reason: ActivityFailure, message: String) : RuntimeException(message)
