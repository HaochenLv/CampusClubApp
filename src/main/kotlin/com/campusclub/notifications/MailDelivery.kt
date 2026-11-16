package com.campusclub.notifications

import com.campusclub.data.Database
import io.ktor.server.application.Application
import jakarta.mail.Message
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Clock
import java.util.Properties
import kotlin.math.min

internal data class QueuedMail(val notificationId: Long, val recipient: String, val body: String, val attempt: Int)

internal class MailOutbox(private val database: Database, private val clock: Clock, private val send: (QueuedMail) -> Unit) {
    // Reserve a single item, then release SQLite before doing any network I/O.
    fun deliverOne(): Boolean {
        val now = clock.instant()
        val next = database.transaction { db ->
            val mail = db.prepareStatement("""SELECT e.notification_id,e.recipient,n.message,e.attempts
                FROM email_outbox e JOIN notifications n ON n.id=e.notification_id
                WHERE e.sent_at IS NULL AND e.next_attempt<=? ORDER BY e.next_attempt,e.notification_id LIMIT 1""").use { s ->
                s.setLong(1, now.epochSecond)
                s.executeQuery().use { rows -> if (!rows.next()) null else QueuedMail(
                    rows.getLong(1), rows.getString(2), rows.getString(3), rows.getInt(4) + 1) }
            } ?: return@transaction null
            db.prepareStatement("UPDATE email_outbox SET attempts=?,next_attempt=? WHERE notification_id=?").use { s ->
                s.setInt(1, mail.attempt); s.setLong(2, now.epochSecond + 300); s.setLong(3, mail.notificationId); s.executeUpdate()
            }
            mail
        } ?: return false
        val failure = try { send(next); null } catch (error: Exception) { error.javaClass.simpleName }
        val completed = clock.instant()
        database.transaction { db ->
            db.prepareStatement("""UPDATE email_outbox SET sent_at=?,last_error=?,next_attempt=?
                WHERE notification_id=? AND attempts=? AND sent_at IS NULL""").use { s ->
                val retrySeconds = min(3600L, 30L shl min(7, next.attempt - 1))
                s.setString(1, if (failure == null) completed.toString() else null); s.setString(2, failure)
                s.setLong(3, completed.epochSecond + retrySeconds); s.setLong(4, next.notificationId); s.setInt(5, next.attempt)
                s.executeUpdate()
            }
        }
        return true
    }
}

internal class SmtpDelivery(private val host: String, private val port: Int, private val sender: InternetAddress,
                            private val username: String?, private val password: String?) {
    private val session = Session.getInstance(Properties().apply {
        for (key in listOf("connectiontimeout","timeout","writetimeout")) setProperty("mail.smtp.$key", "10000")
        val local = host in setOf("127.0.0.1","localhost","::1")
        setProperty("mail.smtp.starttls.enable", (!local).toString())
        setProperty("mail.smtp.starttls.required", (!local).toString())
        setProperty("mail.smtp.ssl.checkserveridentity", "true")
        setProperty("mail.smtp.auth", (username != null).toString())
    })

    fun send(mail: QueuedMail) {
        val message = MimeMessage(session).apply {
            setFrom(sender)
            setRecipient(Message.RecipientType.TO, InternetAddress(mail.recipient, true))
            setSubject("Campus Club activity update", "UTF-8")
            setText(mail.body, "UTF-8")
            saveChanges()
        }
        session.getTransport("smtp").use { transport ->
            transport.connect(host, port, username, password)
            transport.sendMessage(message, message.allRecipients)
        }
    }
}

internal fun Application.startMailDelivery(database: Database, clock: Clock) {
    val host = System.getenv("CAMPUS_CLUB_SMTP_HOST")?.takeIf { it.isNotBlank() } ?: return
    val delivery = try {
        val from = InternetAddress(System.getenv("CAMPUS_CLUB_MAIL_FROM") ?: "campus-club@localhost", true)
        val port = System.getenv("CAMPUS_CLUB_SMTP_PORT")?.toInt() ?: 587
        require(port in 1..65535)
        SmtpDelivery(host, port, from, System.getenv("CAMPUS_CLUB_SMTP_USER"), System.getenv("CAMPUS_CLUB_SMTP_PASSWORD"))
    } catch (error: Exception) {
        environment.log.warn("Email configuration is invalid. Pending notifications will stay in the outbox.")
        return
    }
    val outbox = MailOutbox(database, clock, delivery::send)
    launch(Dispatchers.IO) {
        while (isActive) {
            val found = try { outbox.deliverOne() } catch (error: Exception) {
                environment.log.warn("Could not process the email outbox: ${error.javaClass.simpleName}")
                false
            }
            if (!found) delay(5_000)
        }
    }
}
