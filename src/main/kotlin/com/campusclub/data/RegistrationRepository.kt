package com.campusclub.data

import com.campusclub.activities.ActivityDetails
import com.campusclub.activities.PublishedActivity
import com.campusclub.http.ApiException
import com.campusclub.registrations.RegistrationAvailability
import com.campusclub.registrations.RegistrationResult
import com.campusclub.registrations.RegistrationStatus
import com.campusclub.registrations.UserRegistration
import io.ktor.http.HttpStatusCode
import java.sql.Connection
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant

class RegistrationRepository(private val database: Database, private val clock: Clock = Clock.systemUTC()) {
    fun availability(userId: Long): List<RegistrationAvailability> = database.read { connection ->
        val isStudent = connection.accountType(userId) == "STUDENT"
        val now = clock.instant()
        connection.prepareStatement(
            """SELECT $ACTIVITY_COLUMNS,
                (SELECT COUNT(*) FROM registrations r WHERE r.activity_id=a.id AND r.status='REGISTERED') AS registered_count,
                (SELECT r.id FROM registrations r WHERE r.activity_id=a.id AND r.student_id=? AND r.status='REGISTERED') AS own_registration_id
                $ACTIVITY_JOINS WHERE v.review_status='APPROVED' AND c.status='ACTIVE' AND a.cancelled_at IS NULL AND a.removed_at IS NULL
                ORDER BY v.starts_at, a.id""",
        ).use { statement ->
            statement.setLong(1, userId)
            statement.executeQuery().use { rows -> buildList {
                while (rows.next()) {
                    val activity = rows.activity()
                    val count = rows.getInt("registered_count")
                    val remaining = (activity.details.capacity - count).coerceAtLeast(0)
                    val registrationId = rows.getLong("own_registration_id").let { if (rows.wasNull()) null else it }
                    val status = when {
                        now.isBefore(Instant.parse(activity.details.registrationOpensAt)) -> RegistrationStatus.NOT_OPEN
                        !now.isBefore(Instant.parse(activity.details.registrationClosesAt)) -> RegistrationStatus.CLOSED
                        remaining == 0 -> RegistrationStatus.FULL
                        else -> RegistrationStatus.OPEN
                    }
                    add(RegistrationAvailability(activity.id, count, remaining, status, registrationId,
                        canRegister = isStudent && registrationId == null && status == RegistrationStatus.OPEN,
                        canWithdraw = isStudent && registrationId != null && now.isBefore(Instant.parse(activity.details.registrationClosesAt))))
                }
            } }
        }
    }

    fun mine(userId: Long): List<UserRegistration> = database.read { connection ->
        if (connection.accountType(userId) != "STUDENT") return@read emptyList()
        val now = clock.instant()
        connection.prepareStatement(
            """SELECT r.id AS registration_id, r.registered_at,r.status,r.round_no,m.remind_at, $ACTIVITY_COLUMNS
                FROM registrations r JOIN activities a ON a.id=r.activity_id
                JOIN registration_rounds rr ON rr.activity_id=r.activity_id AND rr.round_no=r.round_no
                JOIN activity_versions v ON v.id=COALESCE(rr.final_version_id,a.published_version_id) AND v.activity_id=a.id
                JOIN clubs c ON c.id=a.club_id
                LEFT JOIN activity_reminders m ON m.registration_id=r.id
                WHERE r.student_id=? AND r.status IN ('REGISTERED','CANCELLED','SUPERSEDED')
                ORDER BY v.starts_at, r.id""",
        ).use { statement ->
            statement.setLong(1, userId)
            statement.executeQuery().use { rows -> buildList {
                // Keep registrations visible when a club is deactivated or the deadline passes.
                while (rows.next()) add(rows.registration(now))
            } }
        }
    }

    fun register(userId: Long, activityId: Long, expectedVersion: Long? = null): RegistrationResult = database.transaction { connection ->
        connection.requireStudent(userId)
        val activity = connection.publishedActivity(activityId)
        // Capture time after obtaining the write lock, including when another request made us wait.
        val now = clock.instant()
        connection.prepareStatement(
            "SELECT id, registered_at, round_no FROM registrations WHERE activity_id=? AND student_id=? AND status='REGISTERED'",
        ).use { statement ->
            statement.setLong(1, activityId); statement.setLong(2, userId)
            statement.executeQuery().use { rows ->
                if (rows.next()) return@transaction RegistrationResult(
                    UserRegistration(rows.getLong("id"), activity, rows.getString("registered_at"),
                        now.isBefore(Instant.parse(activity.details.registrationClosesAt)), round=rows.getInt("round_no")), created = false,
                )
            }
        }
        if (expectedVersion != null && expectedVersion != activity.versionId)
            throw ApiException(HttpStatusCode.Conflict, "This activity changed. Review the latest details before registering.")
        if (now.isBefore(Instant.parse(activity.details.registrationOpensAt))) {
            throw ApiException(HttpStatusCode.Conflict, "Registration has not opened yet.")
        }
        if (!now.isBefore(Instant.parse(activity.details.registrationClosesAt))) {
            throw ApiException(HttpStatusCode.Conflict, "Registration is closed.")
        }
        val count = connection.prepareStatement(
            "SELECT COUNT(*) FROM registrations WHERE activity_id=? AND status='REGISTERED'",
        ).use { statement ->
            statement.setLong(1, activityId)
            statement.executeQuery().use { rows -> rows.next(); rows.getInt(1) }
        }
        if (count >= activity.details.capacity) throw ApiException(HttpStatusCode.Conflict, "Activity is fully booked.")
        // Capacity and uniqueness are checked under the same BEGIN IMMEDIATE transaction as this insert.
        val round = connection.prepareStatement("SELECT round_no FROM registration_rounds WHERE activity_id=? AND ended_at IS NULL").use { s ->
            s.setLong(1,activityId); s.executeQuery().use { rows -> check(rows.next()); rows.getInt(1) }
        }
        connection.prepareStatement(
            "INSERT INTO registrations (activity_id, student_id, status, registered_at, round_no) VALUES (?, ?, 'REGISTERED', ?, ?)",
        ).use { statement ->
            statement.setLong(1, activityId); statement.setLong(2, userId); statement.setString(3, now.toString()); statement.setInt(4, round)
            statement.executeUpdate()
        }
        val id = connection.createStatement().use { statement ->
            statement.executeQuery("SELECT last_insert_rowid()").use { rows -> rows.next(); rows.getLong(1) }
        }
        RegistrationResult(UserRegistration(id, activity, now.toString(), canWithdraw = true, round = round), created = true)
    }

    fun withdraw(userId: Long, registrationId: Long) = database.transaction { connection ->
        connection.requireStudent(userId)
        val now = clock.instant()
        val record = connection.prepareStatement(
            """SELECT r.status, v.registration_closes_at FROM registrations r
                JOIN activities a ON a.id=r.activity_id
                JOIN activity_versions v ON v.id=a.published_version_id AND v.activity_id=a.id
                WHERE r.id=? AND r.student_id=?""",
        ).use { statement ->
            statement.setLong(1, registrationId); statement.setLong(2, userId)
            statement.executeQuery().use { rows ->
                if (rows.next()) rows.getString("status") to Instant.parse(rows.getString("registration_closes_at")) else null
            }
        } ?: throw ApiException(HttpStatusCode.NotFound, "Registration not found.")
        if (record.first == "WITHDRAWN") return@transaction
        if (record.first != "REGISTERED") throw ApiException(HttpStatusCode.Conflict, "This booking is no longer active.")
        if (!now.isBefore(record.second)) throw ApiException(HttpStatusCode.Conflict, "Registration is closed. You can no longer withdraw.")
        // Preserve the old record so withdrawing and registering again leaves an accurate history.
        connection.prepareStatement("UPDATE registrations SET status='WITHDRAWN', withdrawn_at=? WHERE id=?").use { statement ->
            statement.setString(1, now.toString()); statement.setLong(2, registrationId); statement.executeUpdate()
        }
        Unit
    }

    private fun Connection.accountType(userId: Long): String = prepareStatement(
        """SELECT i.account_type FROM app_users u JOIN university_identities i ON i.id=u.identity_id
            WHERE u.id=? AND u.status='ACTIVE'""",
    ).use { statement ->
        statement.setLong(1, userId)
        statement.executeQuery().use { rows ->
            if (rows.next()) rows.getString(1) else throw ApiException(HttpStatusCode.Unauthorized, "Account is no longer active. Sign in again.")
        }
    }

    private fun Connection.requireStudent(userId: Long) {
        if (accountType(userId) != "STUDENT") throw ApiException(HttpStatusCode.Forbidden, "Only students can register for activities.")
    }

    private fun Connection.publishedActivity(activityId: Long): PublishedActivity = prepareStatement(
        "SELECT $ACTIVITY_COLUMNS, a.removed_at $ACTIVITY_JOINS WHERE a.id=? AND v.review_status='APPROVED' AND c.status='ACTIVE'",
    ).use { statement ->
        statement.setLong(1, activityId)
        statement.executeQuery().use { rows ->
            if (!rows.next()) throw ApiException(HttpStatusCode.NotFound, "Published activity not found.")
            if (rows.getString("cancel_reason") != null) throw ApiException(HttpStatusCode.Conflict, "This activity was cancelled: ${rows.getString("cancel_reason")}")
            if (rows.getString("removed_at") != null) throw ApiException(HttpStatusCode.NotFound, "Published activity not found.")
            rows.activity()
        }
    }

    private fun ResultSet.activity() = PublishedActivity(
        id = getLong("activity_id"), clubId = getLong("club_id"), clubName = getString("club_name"), versionId = getLong("version_id"),
        details = ActivityDetails(getString("title"), getString("description"), getString("location"), getInt("capacity"),
            getString("registration_opens_at"), getString("registration_closes_at"), getString("starts_at"), getString("ends_at"), getString("requirements")),
    )

    private fun ResultSet.registration(now: Instant): UserRegistration {
        val activity = activity()
        val status = getString("status")
        val remindAt = getLong("remind_at").let { if (wasNull()) null else Instant.ofEpochSecond(it).toString() }
        return UserRegistration(getLong("registration_id"), activity, getString("registered_at"),
            status == "REGISTERED" && now.isBefore(Instant.parse(activity.details.registrationClosesAt)),
            status, if (status == "CANCELLED") getString("cancel_reason") else null, getInt("round_no"), remindAt)
    }

    private companion object {
        const val ACTIVITY_COLUMNS = "a.cancel_reason, a.id AS activity_id, a.club_id, c.name AS club_name, v.id AS version_id, v.title, v.description, v.location, v.requirements, v.capacity, v.registration_opens_at, v.registration_closes_at, v.starts_at, v.ends_at"
        const val ACTIVITY_JOINS = """FROM activities a
            JOIN activity_versions v ON v.id=a.published_version_id AND v.activity_id=a.id
            JOIN clubs c ON c.id=a.club_id"""
    }
}
