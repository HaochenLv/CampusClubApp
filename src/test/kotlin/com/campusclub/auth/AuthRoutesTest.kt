package com.campusclub.auth

import com.campusclub.module
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.sql.DriverManager
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AuthRoutesTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `demo students and teacher receive their own profiles`() = testApplication {
        configureApplication()
        val credentials = listOf(
            LoginRequest(AccountType.STUDENT, "s1", "123"),
            LoginRequest(AccountType.STUDENT, "s2", "123"),
            LoginRequest(AccountType.TEACHER, "t1", "123"),
            LoginRequest(AccountType.STUDENT, " S1 ", "123"),
            LoginRequest(AccountType.TEACHER, "T1", "123"),
        )
        val ids = mutableSetOf<Long>()
        for (credentialsForUser in credentials) {
            val login = client.login(credentialsForUser)
            assertEquals(HttpStatusCode.OK, login.status)
            assertEquals(ContentType.Application.Json, login.contentType()?.withoutParameters())
            val user = Json.decodeFromString<UserProfile>(login.bodyAsText())
            assertEquals(credentialsForUser.accountType, user.accountType)
            assertEquals(credentialsForUser.campusNumber.trim().lowercase(), user.campusNumber)
            assertEquals("ACTIVE", user.status)
            assertFalse(login.bodyAsText().contains("password", ignoreCase = true))
            ids.add(user.id)

            val me = client.get("/api/v1/users/me") { header(HttpHeaders.Cookie, login.sessionCookie()) }
            assertEquals(HttpStatusCode.OK, me.status)
            assertEquals(user, Json.decodeFromString<UserProfile>(me.bodyAsText()))
            assertEquals("no-store", me.headers[HttpHeaders.CacheControl])
        }
        assertEquals(3, ids.size)
    }

    @Test
    fun `missing and forged sessions cannot access a profile`() = testApplication {
        configureApplication()
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/users/me").status)
        for (token in listOf("1", "s1", "not-a-real-session")) {
            val response = client.get("/api/v1/users/me") {
                header(HttpHeaders.Cookie, "campus_session=$token")
            }
            assertEquals(HttpStatusCode.Unauthorized, response.status)
            assertEquals(ErrorResponse("Authentication required."), Json.decodeFromString(response.bodyAsText()))
        }
    }

    @Test
    fun `wrong password unknown account and wrong identity type share the same error`() = testApplication {
        configureApplication()
        for (request in listOf(
            LoginRequest(AccountType.STUDENT, "s1", "wrong"),
            LoginRequest(AccountType.STUDENT, "S9999", "123"),
            LoginRequest(AccountType.TEACHER, "s1", "123"),
        )) {
            val response = client.login(request)
            assertEquals(HttpStatusCode.Unauthorized, response.status)
            assertEquals(ErrorResponse("Invalid credentials."), Json.decodeFromString(response.bodyAsText()))
            assertNull(response.headers[HttpHeaders.SetCookie])
        }
    }

    @Test
    fun `invalid JSON and invalid fields are rejected without creating a session`() = testApplication {
        configureApplication()
        val invalidBodies = listOf(
            "{", "{}",
            """{"accountType":"ADMIN","campusNumber":"s1","password":"test"}""",
            Json.encodeToString(LoginRequest(AccountType.STUDENT, "", "password")),
            Json.encodeToString(LoginRequest(AccountType.STUDENT, "s1", "")),
            Json.encodeToString(LoginRequest(AccountType.STUDENT, "s1", "x".repeat(129))),
        )
        for (body in invalidBodies) {
            val response = client.post("/api/v1/auth/login") {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            assertEquals(HttpStatusCode.BadRequest, response.status, body)
            assertEquals(ErrorResponse("Invalid login request."), Json.decodeFromString(response.bodyAsText()))
            assertNull(response.headers[HttpHeaders.SetCookie])
        }
        val wrongType = client.post("/api/v1/auth/login") {
            contentType(ContentType.Text.Plain)
            setBody("s1")
        }
        assertEquals(HttpStatusCode.UnsupportedMediaType, wrongType.status)
    }

    @Test
    fun `login rotates the cookie and logout revokes it without affecting another user`() = testApplication {
        configureApplication()
        val firstLogin = client.login()
        val firstCookie = firstLogin.sessionCookie()
        val cookieHeader = assertNotNull(firstLogin.headers[HttpHeaders.SetCookie])
        assertTrue(cookieHeader.contains("HttpOnly", ignoreCase = true))
        assertTrue(cookieHeader.contains("SameSite=Strict", ignoreCase = true))
        assertTrue(cookieHeader.contains("Max-Age=3600", ignoreCase = true))
        assertTrue(cookieHeader.contains("Path=/", ignoreCase = true))
        assertFalse(cookieHeader.contains("Secure", ignoreCase = true))

        val otherCookie = client.login(
            LoginRequest(AccountType.TEACHER, "t1", "123"),
        ).sessionCookie()
        val replacement = client.login(cookie = firstCookie).sessionCookie()
        assertNotEquals(firstCookie, replacement)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/users/me") {
            header(HttpHeaders.Cookie, firstCookie)
        }.status)

        val logout = client.post("/api/v1/auth/logout") { header(HttpHeaders.Cookie, replacement) }
        assertEquals(HttpStatusCode.NoContent, logout.status)
        assertEquals("", logout.bodyAsText())
        assertTrue(assertNotNull(logout.headers[HttpHeaders.SetCookie]).contains("Max-Age=0", ignoreCase = true))
        // Replay the old cookie manually, even though a browser would have removed it.
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/users/me") {
            header(HttpHeaders.Cookie, replacement)
        }.status)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/users/me") {
            header(HttpHeaders.Cookie, otherCookie)
        }.status)
        assertEquals(HttpStatusCode.NoContent, client.post("/api/v1/auth/logout").status)
    }

    @Test
    fun `server enforces expiration even when a client keeps the cookie`() = testApplication {
        val clock = MutableClock()
        configureApplication(SessionStore(clock))
        val cookie = client.login().sessionCookie()
        clock.now = clock.now.plusSeconds(SessionStore.LIFETIME_SECONDS.toLong())
        val response = client.get("/api/v1/users/me") { header(HttpHeaders.Cookie, cookie) }
        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `restarting the application preserves accounts but discards sessions`() {
        lateinit var oldCookie: String
        var userId = 0L
        testApplication {
            configureApplication()
            val login = client.login()
            oldCookie = login.sessionCookie()
            userId = Json.decodeFromString<UserProfile>(login.bodyAsText()).id
        }
        testApplication {
            configureApplication()
            val staleSession = client.get("/api/v1/users/me") { header(HttpHeaders.Cookie, oldCookie) }
            assertEquals(HttpStatusCode.Unauthorized, staleSession.status)
            val login = client.login()
            assertEquals(HttpStatusCode.OK, login.status)
            assertEquals(userId, Json.decodeFromString<UserProfile>(login.bodyAsText()).id)
        }
    }

    @Test
    fun `suspended account cannot log in or keep using an existing session`() = testApplication {
        configureApplication()
        val cookie = client.login().sessionCookie()
        // No account-management API exists yet; change the fixture directly for this check.
        DriverManager.getConnection("jdbc:sqlite:${directory.resolve("test.db")}").use { connection ->
            connection.createStatement().use {
                it.executeUpdate("UPDATE app_users SET status = 'SUSPENDED'")
            }
        }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/users/me") {
            header(HttpHeaders.Cookie, cookie)
        }.status)
        assertEquals(HttpStatusCode.Forbidden, client.login().status)
    }

    @Test
    fun `foreign origins cannot log in or log out a browser session`() = testApplication {
        configureApplication()
        for (origin in listOf("https://unrelated.example", "null")) {
            val response = client.post("/api/v1/auth/login") {
                header(HttpHeaders.Origin, origin)
                contentType(ContentType.Application.Json)
                setBody(Json.encodeToString(LoginRequest(AccountType.STUDENT, "s1", "123")))
            }
            assertEquals(HttpStatusCode.Forbidden, response.status)
            assertNull(response.headers[HttpHeaders.SetCookie])
        }
        val cookie = client.login().sessionCookie()
        val blockedLogout = client.post("/api/v1/auth/logout") {
            header(HttpHeaders.Cookie, cookie)
            header(HttpHeaders.Origin, "https://unrelated.example")
        }
        assertEquals(HttpStatusCode.Forbidden, blockedLogout.status)
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/users/me") {
            header(HttpHeaders.Cookie, cookie)
        }.status)
        assertEquals(HttpStatusCode.NoContent, client.post("/api/v1/auth/logout") {
            header(HttpHeaders.Cookie, cookie)
            header(HttpHeaders.Origin, "http://127.0.0.1:8080")
        }.status)
    }

    private fun ApplicationTestBuilder.configureApplication(sessions: SessionStore = SessionStore()) {
        application { module(databasePath = directory.resolve("test.db"), sessions = sessions) }
    }

    private suspend fun HttpClient.login(
        request: LoginRequest = LoginRequest(AccountType.STUDENT, "s1", "123"),
        cookie: String? = null,
    ): HttpResponse = post("/api/v1/auth/login") {
        contentType(ContentType.Application.Json)
        if (cookie != null) header(HttpHeaders.Cookie, cookie)
        setBody(Json.encodeToString(request))
    }

    private fun HttpResponse.sessionCookie(): String {
        assertEquals(HttpStatusCode.OK, status)
        return assertNotNull(headers[HttpHeaders.SetCookie]).substringBefore(';')
    }

    private class MutableClock(var now: Instant = Instant.parse("2026-01-01T00:00:00Z")) : Clock() {
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
    }
}
