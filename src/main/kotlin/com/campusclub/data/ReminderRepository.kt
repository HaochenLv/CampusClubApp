package com.campusclub.data

import com.campusclub.http.ApiException
import com.campusclub.registrations.ReminderSetting
import io.ktor.http.HttpStatusCode
import java.sql.Connection
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

class ReminderRepository(private val database: Database, private val clock: Clock) {
    fun set(userId: Long, registrationId: Long, remindAt: String?): ReminderSetting = database.transaction { db ->
        val booking = db.prepareStatement("""SELECT v.starts_at,
            r.status='REGISTERED' AND a.cancelled_at IS NULL AND c.status='ACTIVE' AS eligible
            FROM registrations r
            JOIN app_users u ON u.id=r.student_id AND u.status='ACTIVE'
            JOIN activities a ON a.id=r.activity_id
            JOIN clubs c ON c.id=a.club_id
            JOIN activity_versions v ON v.id=a.published_version_id
            WHERE r.id=? AND r.student_id=?""").use { statement ->
            statement.setLong(1, registrationId)
            statement.setLong(2, userId)
            statement.executeQuery().use { rows ->
                if (!rows.next()) throw ApiException(HttpStatusCode.NotFound, "Registration not found.")
                Instant.parse(rows.getString("starts_at")) to rows.getBoolean("eligible")
            }
        }
        if (remindAt == null) {
            db.removeReminder(registrationId)
            return@transaction ReminderSetting(null)
        }
        val (startsAt, eligible) = booking
        val now = clock.instant()
        if (!eligible || !now.isBefore(startsAt)) {
            throw ApiException(HttpStatusCode.Conflict, "Reminders are available for upcoming activities you are registered for.")
        }
        val time = try {
            Instant.parse(remindAt).truncatedTo(ChronoUnit.SECONDS)
        } catch (_: DateTimeParseException) {
            throw ApiException(HttpStatusCode.BadRequest, "Choose a valid reminder date and time.")
        }
        if (!time.isAfter(now) || !time.isBefore(startsAt)) {
            throw ApiException(HttpStatusCode.BadRequest, "Choose a future reminder time before the activity starts.")
        }
        db.prepareStatement("""INSERT INTO activity_reminders(registration_id,remind_at) VALUES (?,?)
            ON CONFLICT(registration_id) DO UPDATE SET remind_at=excluded.remind_at""").use { statement ->
            statement.setLong(1, registrationId)
            statement.setLong(2, time.epochSecond)
            statement.executeUpdate()
        }
        ReminderSetting(time.toString())
    }

    fun deliverDue() {
        val hasDue = database.read { db ->
            db.prepareStatement("SELECT 1 FROM activity_reminders WHERE remind_at<=? LIMIT 1").use { statement ->
                statement.setLong(1, clock.instant().epochSecond)
                statement.executeQuery().use { it.next() }
            }
        }
        if (!hasDue) return
        database.transaction { db ->
            val now = clock.instant()
            val due = db.prepareStatement("""SELECT m.registration_id,r.student_id,r.activity_id,
                v.title,v.location,v.starts_at, r.status='REGISTERED' AND a.cancelled_at IS NULL
                    AND c.status='ACTIVE' AND u.status='ACTIVE' AS eligible
                FROM activity_reminders m
                JOIN registrations r ON r.id=m.registration_id
                JOIN app_users u ON u.id=r.student_id
                JOIN activities a ON a.id=r.activity_id
                JOIN clubs c ON c.id=a.club_id
                JOIN activity_versions v ON v.id=a.published_version_id
                WHERE m.remind_at<=? ORDER BY m.remind_at,m.registration_id LIMIT 100""").use { statement ->
                statement.setLong(1, now.epochSecond)
                statement.executeQuery().use { rows -> buildList {
                    while (rows.next()) add(DueReminder(
                        rows.getLong("registration_id"), rows.getLong("student_id"), rows.getLong("activity_id"),
                        rows.getString("title"), rows.getString("location"), rows.getString("starts_at"),
                        rows.getBoolean("eligible"),
                    ))
                } }
            }
            // The in-app notice and removal commit together, even when two workers wake up at once.
            for (reminder in due) {
                if (reminder.eligible && now.isBefore(Instant.parse(reminder.startsAt))) {
                    db.notifyUsers(listOf(reminder.studentId), reminder.activityId, "ACTIVITY_REMINDER",
                        "Reminder for ${reminder.title}. Venue: ${reminder.location}.",
                        now, emptyMap(), activityStartsAt = reminder.startsAt)
                }
                db.removeReminder(reminder.registrationId)
            }
        }
    }

    private fun Connection.removeReminder(registrationId: Long) {
        prepareStatement("DELETE FROM activity_reminders WHERE registration_id=?").use { statement ->
            statement.setLong(1, registrationId)
            statement.executeUpdate()
        }
    }

    private data class DueReminder(
        val registrationId: Long, val studentId: Long, val activityId: Long, val title: String,
        val location: String, val startsAt: String, val eligible: Boolean,
    )
}
