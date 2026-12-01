package com.campusclub.data

import com.campusclub.http.ApiException
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import java.sql.Connection
import java.time.Clock
import java.time.Instant

@Serializable
data class UserNotice(val id: Long, val activityId: Long, val kind: String, val message: String,
                      val createdAt: String, val acknowledgedAt: String?, val activityStartsAt: String? = null)

class NotificationRepository(private val database: Database, private val clock: Clock) {
    fun list(userId: Long, history: Boolean): List<UserNotice> = database.read { db ->
        val filter = if (history) "" else "AND acknowledged_at IS NULL"
        db.prepareStatement("""SELECT * FROM notifications WHERE user_id=? $filter ORDER BY id DESC""").use { s ->
            s.setLong(1, userId)
            s.executeQuery().use { rows -> buildList {
                while (rows.next()) add(UserNotice(rows.getLong("id"), rows.getLong("activity_id"),
                    rows.getString("kind"), rows.getString("message"), rows.getString("created_at"), rows.getString("acknowledged_at"),
                    rows.getString("activity_starts_at")))
            } }
        }
    }

    fun acknowledge(userId: Long, id: Long) = database.transaction { db ->
        db.prepareStatement("""UPDATE notifications SET acknowledged_at=COALESCE(acknowledged_at,?)
            WHERE id=? AND user_id=?""").use { s ->
            s.setString(1, clock.instant().toString()); s.setLong(2, id); s.setLong(3, userId)
            if (s.executeUpdate() == 0) throw ApiException(HttpStatusCode.NotFound, "Notice not found.")
        }
    }
}

// Mail is opt-in per demo campus number, independently of in-app delivery.
internal fun configuredMailRecipients(value: String?): Map<String,String> =
    value.orEmpty().split(',').mapNotNull {
        val pair = it.split('=', limit = 2).map(String::trim)
        if (pair.size == 2 && pair.first().isNotEmpty() && pair.last().matches(Regex("""[^@\s,;<>]+@[^@\s,;<>]+""")))
            pair.first().lowercase() to pair.last() else null
    }.toMap()

internal fun Connection.bookedStudents(activityId: Long): List<Long> =
    queryIds("SELECT student_id FROM registrations WHERE activity_id=? AND status='REGISTERED'", activityId)

internal fun Connection.organisers(clubId: Long): List<Long> =
    queryIds("SELECT user_id FROM club_roles WHERE club_id=? AND role='ORGANISER'", clubId)

internal fun Connection.queryIds(sql: String, id: Long): List<Long> = prepareStatement(sql).use { s ->
    s.setLong(1, id)
    s.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getLong(1)) } }
}

internal fun Connection.notifyUsers(users: Collection<Long>, activityId: Long, kind: String, message: String,
                                    time: Instant, mailRecipients: Map<String,String>, activityStartsAt: String? = null) {
    for (userId in users.distinct()) {
        prepareStatement("""INSERT INTO notifications(user_id,activity_id,kind,message,created_at,activity_starts_at)
            VALUES(?,?,?,?,?,?)""").use { s ->
            s.setLong(1, userId); s.setLong(2, activityId); s.setString(3, kind)
            s.setString(4, message); s.setString(5, time.toString()); s.setString(6, activityStartsAt); s.executeUpdate()
        }
        if (mailRecipients.isEmpty()) continue
        val number = prepareStatement("""SELECT i.campus_number FROM university_identities i
            JOIN app_users u ON u.identity_id=i.id WHERE u.id=?""").use { s ->
            s.setLong(1, userId); s.executeQuery().use { rows -> rows.next(); rows.getString(1) }
        }
        val recipient = mailRecipients[number.lowercase()] ?: continue
        prepareStatement("INSERT INTO email_outbox(notification_id,recipient) VALUES(last_insert_rowid(),?)").use { s ->
            s.setString(1, recipient); s.executeUpdate()
        }
    }
}
