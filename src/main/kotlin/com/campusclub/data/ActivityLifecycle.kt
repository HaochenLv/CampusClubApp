package com.campusclub.data

import com.campusclub.activities.*
import java.sql.Connection
import java.time.Instant

// All functions here participate in the organiser, review or club-status write transaction.
internal fun Connection.publishVersion(activityId: Long, version: ActivityVersion, previous: ActivityVersion?,
                                       now: Instant, mail: Map<String,String>) {
    val details = version.details
    val students = bookedStudents(activityId)
    val needsNewRound = previous != null && details.capacity < students.size
    if (needsNewRound && !Instant.parse(details.registrationOpensAt).isAfter(now)) {
        throw ActivityException(ActivityFailure.CONFLICT,
            "The new capacity is below the current registrations. Choose a future registration opening before approving.")
    }
    if (needsNewRound) {
        endRound(activityId, "SUPERSEDED", now)
        notifyUsers(students, activityId, "RE_REGISTER",
            "${details.title}: capacity changed to ${details.capacity}. Your previous booking has ended. Register again from ${details.registrationOpensAt}.",
            now, mail)
    }
    if (previous == null || needsNewRound) {
        prepareStatement("""INSERT INTO registration_rounds(activity_id,round_no,initial_version_id)
            SELECT ?,COALESCE(MAX(round_no),0)+1,? FROM registration_rounds WHERE activity_id=?""").use { s ->
            s.setLong(1, activityId); s.setLong(2, version.id); s.setLong(3, activityId); s.executeUpdate()
        }
    }
    if (previous != null && !needsNewRound && previous.details != details) {
        if (previous.details.startsAt != details.startsAt) {
            prepareStatement("""DELETE FROM activity_reminders WHERE remind_at>=?
                AND registration_id IN (SELECT id FROM registrations WHERE activity_id=? AND status='REGISTERED')""").use { s ->
                val starts = Instant.parse(details.startsAt)
                s.setLong(1, starts.epochSecond + if (starts.nano == 0) 0 else 1)
                s.setLong(2, activityId)
                s.executeUpdate()
            }
        }
        notifyUsers(students, activityId, "ACTIVITY_CHANGED",
            "${details.title} has updated details. Venue: ${details.location}. Starts: ${details.startsAt}. Ends: ${details.endsAt}. Your place is kept.",
            now, mail)
    }
    prepareStatement("UPDATE activities SET published_version_id=? WHERE id=?").use { s ->
        s.setLong(1, version.id); s.setLong(2, activityId); s.executeUpdate()
    }
}

private fun Connection.endRound(activityId: Long, status: String, now: Instant) {
    prepareStatement("UPDATE registrations SET status=? WHERE activity_id=? AND status='REGISTERED'").use { s ->
        s.setString(1, status); s.setLong(2, activityId); s.executeUpdate()
    }
    prepareStatement("UPDATE registration_rounds SET ended_at=?, final_version_id=(SELECT published_version_id FROM activities WHERE id=registration_rounds.activity_id) WHERE activity_id=? AND ended_at IS NULL").use { s ->
        s.setString(1, now.toString()); s.setLong(2, activityId); s.executeUpdate()
    }
}

internal fun Connection.cancelPublished(id: Long, title: String, reason: String, actor: String,
                                        now: Instant, mail: Map<String,String>) {
    val students = bookedStudents(id)
    prepareStatement("UPDATE activities SET cancel_reason=?,cancelled_at=?,cancelled_by=? WHERE id=? AND cancelled_at IS NULL").use { s ->
        s.setString(1, reason); s.setString(2, now.toString()); s.setString(3, actor); s.setLong(4, id)
        if (s.executeUpdate() == 0) throw ActivityException(ActivityFailure.CONFLICT, "This activity was already cancelled.")
    }
    invalidateSubmissions(id, reason)
    endRound(id, "CANCELLED", now)
    notifyUsers(students, id, "CANCELLED", "$title was cancelled. Reason: $reason", now, mail)
}

internal fun Connection.invalidateSubmissions(activityId: Long, reason: String) {
    prepareStatement("""UPDATE activity_versions SET invalid_reason=? WHERE activity_id=?
        AND review_status IN ('PENDING_REVIEW','DRAFT') AND invalid_reason IS NULL AND discarded_at IS NULL""").use { s ->
        s.setString(1, reason); s.setLong(2, activityId); s.executeUpdate()
    }
}

internal fun Connection.deactivateClubActivities(clubId: Long, adminId: Long, now: Instant, mail: Map<String,String>) {
    val reason = "The administrator deactivated this club."
    val future = prepareStatement("""SELECT a.id,v.title,v.starts_at FROM activities a
        JOIN activity_versions v ON v.id=a.published_version_id
        WHERE a.club_id=? AND a.cancelled_at IS NULL AND a.removed_at IS NULL""").use { s ->
        s.setLong(1, clubId)
        s.executeQuery().use { rows -> buildList {
            while (rows.next()) if (Instant.parse(rows.getString("starts_at")).isAfter(now)) {
                add(rows.getLong("id") to rows.getString("title"))
            }
        } }
    }
    for ((id, title) in future) cancelPublished(id, title, reason, "ADMIN:$adminId", now, mail)
    // A pending item never reappears in the queue just because the club is reactivated.
    prepareStatement("""UPDATE activity_versions SET invalid_reason=? WHERE review_status='PENDING_REVIEW'
        AND invalid_reason IS NULL AND activity_id IN (SELECT id FROM activities WHERE club_id=?)""").use { s ->
        s.setString(1, reason); s.setLong(2, clubId); s.executeUpdate()
    }
}
