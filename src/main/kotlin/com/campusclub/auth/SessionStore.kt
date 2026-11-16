package com.campusclub.auth

import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

class SessionStore(private val clock: Clock = Clock.systemUTC()) {
    companion object {
        const val LIFETIME_SECONDS = 3_600
    }

    private data class Session(val userId: Long, val expiresAt: Instant, val epoch: Long)

    private val sessions = ConcurrentHashMap<String, Session>()
    private val random = SecureRandom()

    fun create(userId: Long, epoch: Long = 0): String {
        val now = clock.instant()
        sessions.entries.removeIf { !it.value.expiresAt.isAfter(now) }

        // The cookie carries only an unpredictable identifier, never a user ID.
        val token = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(ByteArray(32).also(random::nextBytes))
        sessions[token] = Session(userId, now.plusSeconds(LIFETIME_SECONDS.toLong()), epoch)
        return token
    }

    fun findUserId(token: String?): Long? {
        if (token == null) return null
        val session = sessions[token] ?: return null
        if (!session.expiresAt.isAfter(clock.instant())) {
            sessions.remove(token, session)
            return null
        }
        return session.userId
    }

    fun matchesEpoch(token: String?, epoch: Long): Boolean = token != null && sessions[token]?.epoch == epoch

    fun invalidate(token: String?) {
        if (token != null) sessions.remove(token)
    }
}
