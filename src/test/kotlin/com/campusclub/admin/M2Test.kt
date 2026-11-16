package com.campusclub.admin

import com.campusclub.adminModule
import com.campusclub.module
import com.campusclub.auth.*
import com.campusclub.clubs.*
import com.campusclub.data.*
import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.*

class M2Test {
    @TempDir lateinit var directory: Path
    private val dbPath get() = directory.resolve("test.db")
    private val password get() = Files.readAllLines(directory.resolve("admin-initial-password.txt"))[1].substringAfter('=')

    private fun fixture(): ClubRepository {
        AccountRepository(dbPath)
        initializeAdmin(dbPath)
        return ClubRepository(Database(dbPath))
    }
    private fun ApplicationTestBuilder.admin(sessions: SessionStore = SessionStore()) {
        application { adminModule(dbPath, sessions) }
    }
    private suspend fun HttpClient.adminLogin(cookie: String? = null, secret: String = password): HttpResponse = post("/admin/api/auth/login") {
        contentType(ContentType.Application.Json)
        if (cookie != null) header(HttpHeaders.Cookie, cookie)
        setBody(Json.encodeToString(AdminLoginRequest("admin", secret)))
    }
    private fun HttpResponse.cookie(): String {
        assertEquals(HttpStatusCode.OK, status, "Expected a successful login")
        return assertNotNull(headers[HttpHeaders.SetCookie]).substringBefore(';')
    }
    private suspend fun HttpClient.write(path: String, cookie: String, body: String, method: HttpMethod = HttpMethod.Post) = request(path) {
        this.method = method
        header(HttpHeaders.Cookie, cookie)
        contentType(ContentType.Application.Json)
        setBody(body)
    }
    private suspend fun HttpClient.read(path: String, cookie: String) = get(path) { header(HttpHeaders.Cookie, cookie) }

    @Test fun `admin initialization is private idempotent and preserves M1 accounts`() {
        val accounts = AccountRepository(dbPath)
        val old = accounts.findForLogin(AccountType.STUDENT, "s1")!!
        val file = assertNotNull(initializeAdmin(dbPath))
        val original = Files.readString(file)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        assertNull(initializeAdmin(dbPath))
        assertEquals(original, Files.readString(file))
        val admin = AdminRepository(Database(dbPath)).findForLogin("admin")!!
        assertTrue(PasswordHasher.verify(password, admin.passwordHash))
        assertNotEquals(password, admin.passwordHash)
        assertEquals(old, AccountRepository(dbPath).findForLogin(AccountType.STUDENT, "s1"))
        assertEquals(1, AdminRepository(Database(dbPath)).auditLogs().size)
    }

    @Test fun `existing credentials file is never overwritten during initialization`() {
        val file = directory.resolve("admin-initial-password.txt")
        Files.writeString(file, "preserve this file")
        assertFailsWith<java.nio.file.FileAlreadyExistsException> { initializeAdmin(dbPath) }
        assertEquals("preserve this file", Files.readString(file))
        assertNull(AdminRepository(Database(dbPath)).findById(1))
    }

    @Test fun `admin authentication rotates revokes and rejects invalid requests`() = testApplication {
        fixture(); admin()
        assertEquals(HttpStatusCode.Unauthorized, client.get("/admin/api/users").status)
        assertEquals(HttpStatusCode.Unauthorized, client.adminLogin(secret = "wrong").status)
        for (body in listOf("{", "{}", """{"username":"admin","password":""}""")) {
            assertEquals(HttpStatusCode.BadRequest, client.write("/admin/api/auth/login", "", body).status)
        }
        assertEquals(HttpStatusCode.UnsupportedMediaType, client.post("/admin/api/auth/login") { setBody("admin") }.status)
        val login = client.adminLogin()
        val cookie = login.cookie()
        val header = login.headers[HttpHeaders.SetCookie]!!
        assertTrue(header.contains("Path=/admin"))
        assertTrue(header.contains("HttpOnly"))
        assertTrue(header.contains("SameSite=Strict"))
        assertFalse(login.bodyAsText().contains("password"))
        val replacement = client.adminLogin(cookie).cookie()
        assertNotEquals(cookie, replacement)
        assertEquals(HttpStatusCode.Unauthorized, client.read("/admin/api/auth/me", cookie).status)
        assertEquals(HttpStatusCode.OK, client.read("/admin/api/auth/me", replacement).status)
        assertEquals(HttpStatusCode.NoContent, client.write("/admin/api/auth/logout", replacement, "{}").status)
        assertEquals(HttpStatusCode.Unauthorized, client.read("/admin/api/users", replacement).status)
        assertEquals(HttpStatusCode.NoContent, client.post("/admin/api/auth/logout").status)
    }

    @Test fun `admin session cannot cross listeners and ordinary sessions cannot become admin`() {
        fixture()
        val userSessions = SessionStore()
        val userToken = userSessions.create(1)
        lateinit var adminCookie: String
        testApplication {
            admin()
            adminCookie = client.adminLogin().cookie()
            for (cookie in listOf("campus_session=$userToken", "campus_admin_session=$userToken")) {
                assertEquals(HttpStatusCode.Unauthorized, client.read("/admin/api/users", cookie).status)
            }
            assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/users/me").status)
        }
        testApplication {
            application { module(dbPath, userSessions) }
            assertEquals(HttpStatusCode.NotFound, client.read("/admin/api/users", adminCookie).status)
            assertEquals(HttpStatusCode.NotFound, client.get("/admin/").status)
            assertEquals(HttpStatusCode.NotFound, client.get("/assets/admin.html").status)
            assertEquals(HttpStatusCode.Unauthorized, client.read("/api/v1/users/me", adminCookie).status)
            assertEquals(HttpStatusCode.Unauthorized, client.read("/api/v1/users/me", adminCookie.replace("campus_admin_session", "campus_session")).status)
            assertEquals(HttpStatusCode.OK, client.read("/api/v1/users/me", "campus_session=$userToken").status)
        }
    }

    @Test fun `admin origin protection rejects writes from student port even on the same host`() = testApplication {
        fixture(); admin()
        val cookie = client.adminLogin().cookie()
        for (origin in listOf("http://127.0.0.1:8080", "https://unrelated.example", "null")) {
            for ((path, method) in listOf("/admin/api/auth/logout" to HttpMethod.Post, "/admin/api/clubs/1/status" to HttpMethod.Patch, "/admin/api/clubs/1/roles/1/ORGANISER" to HttpMethod.Delete)) {
                val result = client.request(path) {
                    this.method = method
                    header(HttpHeaders.Origin, origin)
                    header(HttpHeaders.Cookie, cookie)
                    contentType(ContentType.Application.Json); setBody("{}")
                }
                assertEquals(HttpStatusCode.Forbidden, result.status)
            }
        }
        assertEquals(HttpStatusCode.OK, client.read("/admin/api/auth/me", cookie).status)
        assertEquals(HttpStatusCode.NoContent, client.post("/admin/api/auth/logout") {
            header(HttpHeaders.Origin, "http://127.0.0.1:8081"); header(HttpHeaders.Cookie, cookie)
        }.status)
    }

    @Test fun `admin creates club with initial roles and can grant revoke and change status`() = testApplication {
        fixture(); admin()
        val cookie = client.adminLogin().cookie()
        val created = client.write("/admin/api/clubs", cookie, """{"name":"Music Club","organiserId":1,"reviewerId":3,"description":"Play together"}""")
        assertEquals(HttpStatusCode.Created, created.status)
        val club = Json.decodeFromString<Club>(created.bodyAsText())
        val path = "/admin/api/clubs/${club.id}"
        assertEquals(2, Json.decodeFromString<List<RoleAssignment>>(client.read("$path/roles", cookie).bodyAsText()).size)
        val grant = """{"userId":2,"role":"ORGANISER","reason":"Club handover"}"""
        assertEquals(HttpStatusCode.Created, client.write("$path/roles", cookie, grant).status)
        assertEquals(HttpStatusCode.Conflict, client.write("$path/roles", cookie, grant).status)
        assertEquals(HttpStatusCode.NoContent, client.write("$path/roles/2/ORGANISER", cookie, """{"reason":"Club handover"}""", HttpMethod.Delete).status)
        assertEquals(HttpStatusCode.NoContent, client.write("$path/roles/2/ORGANISER", cookie, """{"reason":"Club handover"}""", HttpMethod.Delete).status)
        assertEquals(HttpStatusCode.OK, client.write("$path/status", cookie, """{"status":"INACTIVE"}""", HttpMethod.Patch).status)
        assertEquals(HttpStatusCode.Conflict, client.write("$path/roles", cookie, grant).status)
        assertEquals(HttpStatusCode.OK, client.write("$path/status", cookie, """{"status":"ACTIVE"}""", HttpMethod.Patch).status)
        val audit = client.read("/admin/api/audit-logs", cookie).bodyAsText()
        assertTrue(audit.contains("CLUB_CREATED")); assertTrue(audit.contains("ROLE_GRANTED")); assertTrue(audit.contains("ROLE_REVOKED"))
        assertFalse(audit.contains("password", ignoreCase = true)); assertFalse(audit.contains(cookie.substringAfter('=')))
        val userBody = client.read("/admin/api/users", cookie).bodyAsText()
        assertFalse(userBody.contains("password"))
        assertEquals(3, Json.decodeFromString<List<UserProfile>>(userBody).size)
    }

    @Test fun `club validation and transaction failures leave no partial records`() = testApplication {
        val clubs = fixture(); admin()
        val cookie = client.adminLogin().cookie()
        for ((body, status) in listOf(
            """{"name":"","organiserId":1,"reviewerId":3}""" to HttpStatusCode.BadRequest,
            """{"name":"Missing","organiserId":1,"reviewerId":999}""" to HttpStatusCode.NotFound,
        )) assertEquals(status, client.write("/admin/api/clubs", cookie, body).status)
        assertTrue(clubs.listClubs().isEmpty())
        assertFalse(AdminRepository(Database(dbPath)).auditLogs().any { it.action == "CLUB_CREATED" })
        // An audit foreign-key failure must roll back the club and both initial roles too.
        assertFailsWith<java.sql.SQLException> { clubs.create(999, CreateClubRequest("Rollback", 1, 3)) }
        assertTrue(clubs.listClubs().isEmpty())
        val club = clubs.create(1, CreateClubRequest("Music", 1, 3))
        assertEquals(HttpStatusCode.Conflict, client.write("/admin/api/clubs", cookie, """{"name":" music ","organiserId":1,"reviewerId":3}""").status)
        for (body in listOf("""{"userId":2,"role":"ADMIN"}""", """{"userId":2,"role":"UNKNOWN"}""")) {
            assertEquals(HttpStatusCode.BadRequest, client.write("/admin/api/clubs/${club.id}/roles", cookie, body).status)
        }
        Database(dbPath).transaction { it.createStatement().use { s -> s.executeUpdate("UPDATE app_users SET status = 'SUSPENDED' WHERE id = 2") } }
        assertEquals(HttpStatusCode.Conflict, client.write("/admin/api/clubs/${club.id}/roles", cookie, """{"userId":2,"role":"ORGANISER","reason":"Club handover"}""").status)
        assertEquals(HttpStatusCode.Conflict, client.write("/admin/api/clubs/${club.id}/roles", cookie, """{"userId":2,"role":"REVIEWER","reason":"Club handover"}""").status)
        assertEquals(HttpStatusCode.Conflict, client.write("/admin/api/clubs", cookie, """{"name":"Suspended reviewer","organiserId":3,"reviewerId":2}""").status)
        assertEquals(1, clubs.listClubs().size)
        assertEquals(HttpStatusCode.BadRequest, client.read("/admin/api/clubs/no-id/roles", cookie).status)
        assertEquals(HttpStatusCode.NotFound, client.read("/admin/api/clubs/999/roles", cookie).status)
    }

    @Test fun `admin can assign either club role to students and teachers`() = testApplication {
        fixture(); admin()
        val cookie = client.adminLogin().cookie()
        val created = client.write("/admin/api/clubs", cookie, """{"name":"Shared roles","organiserId":3,"reviewerId":1}""")
        assertEquals(HttpStatusCode.Created, created.status)
        val club = Json.decodeFromString<Club>(created.bodyAsText())
        val path = "/admin/api/clubs/${club.id}/roles"
        assertEquals(HttpStatusCode.Created, client.write(path, cookie, """{"userId":1,"role":"ORGANISER","reason":"Club handover"}""").status)
        assertEquals(HttpStatusCode.Created, client.write(path, cookie, """{"userId":3,"role":"REVIEWER","reason":"Club handover"}""").status)
        val roles = Json.decodeFromString<List<RoleAssignment>>(client.read(path, cookie).bodyAsText())
        for (userId in listOf(1L, 3L)) {
            assertEquals(setOf(ClubRole.ORGANISER, ClubRole.REVIEWER), roles.filter { it.userId == userId }.map { it.role }.toSet())
        }
    }

    @Test fun `club scoped permissions react immediately to grant revoke deactivation and suspension`() = testApplication {
        val clubs = fixture()
        val music = clubs.create(1, CreateClubRequest("Music", 1, 3))
        val art = clubs.create(1, CreateClubRequest("Art", 2, 3))
        val sessions = SessionStore()
        val student = "campus_session=${sessions.create(1)}"
        val teacher = "campus_session=${sessions.create(3)}"
        application { module(dbPath, sessions) }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/clubs").status)
        assertEquals(HttpStatusCode.OK, client.read("/api/v1/clubs/${music.id}/management", student).status)
        assertEquals(HttpStatusCode.Forbidden, client.read("/api/v1/clubs/${art.id}/management", student).status)
        assertEquals(2, Json.decodeFromString<List<ClubMembership>>(client.read("/api/v1/users/me/roles", teacher).bodyAsText()).size)
        clubs.grant(1, art.id, AssignRoleRequest(1, ClubRole.ORGANISER, "Club handover"))
        assertEquals(HttpStatusCode.OK, client.read("/api/v1/clubs/${art.id}/management", student).status)
        clubs.revoke(1, music.id, 1, ClubRole.ORGANISER, "Club handover")
        assertEquals(HttpStatusCode.Forbidden, client.read("/api/v1/clubs/${music.id}/management", student).status)
        clubs.changeStatus(1, art.id, ClubStatus.INACTIVE)
        assertEquals(HttpStatusCode.Forbidden, client.read("/api/v1/clubs/${art.id}/management", student).status)
        assertEquals(1, Json.decodeFromString<List<Club>>(client.read("/api/v1/clubs", student).bodyAsText()).size)
        clubs.changeStatus(1, art.id, ClubStatus.ACTIVE)
        assertEquals(HttpStatusCode.OK, client.read("/api/v1/clubs/${art.id}/management", student).status)
        Database(dbPath).transaction { it.createStatement().use { s -> s.executeUpdate("UPDATE app_users SET status = 'SUSPENDED' WHERE id = 1") } }
        assertEquals(HttpStatusCode.Unauthorized, client.read("/api/v1/clubs", student).status)
    }

    @Test fun `admin restart preserves clubs and credentials but discards sessions`() {
        val clubs = fixture()
        val club = clubs.create(1, CreateClubRequest("Persisted Club", 1, 3))
        lateinit var old: String
        testApplication { admin(); old = client.adminLogin().cookie() }
        testApplication {
            admin()
            assertEquals(HttpStatusCode.Unauthorized, client.read("/admin/api/clubs", old).status)
            val cookie = client.adminLogin().cookie()
            assertEquals(listOf(club), Json.decodeFromString<List<Club>>(client.read("/admin/api/clubs", cookie).bodyAsText()))
        }
    }

    @Test fun `expired admin session is rejected by the server`() = testApplication {
        fixture()
        val start = Instant.parse("2026-01-01T00:00:00Z")
        var now = start
        val clock = object : Clock() {
            override fun instant() = now
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId): Clock = Clock.fixed(now, zone)
        }
        admin(SessionStore(clock))
        val cookie = client.adminLogin().cookie()
        now = start.plusSeconds(3600)
        assertEquals(HttpStatusCode.Unauthorized, client.read("/admin/api/clubs", cookie).status)
    }

    @Test fun `pages and local emblem are served while missing API routes stay missing`() {
        testApplication {
            application { module(dbPath) }
            val page = client.get("/")
            assertEquals(HttpStatusCode.OK, page.status)
            assertTrue(page.bodyAsText().contains("Southwest Jiaotong University"))
            assertTrue(page.bodyAsText().contains("/assets/student.js"))
            assertTrue(page.headers["Content-Security-Policy"]!!.contains("script-src 'self'"))
            assertEquals(ContentType.Image.PNG, client.get("/assets/swjtu-emblem.png").contentType()?.withoutParameters())
            assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/unknown").status)
            assertEquals(HttpStatusCode.BadRequest, client.get("/assets/../admin.html").status)
        }
        testApplication {
            admin()
            val page = client.get("/admin/")
            assertEquals(HttpStatusCode.OK, page.status)
            assertTrue(page.bodyAsText().contains("/assets/admin.js"))
            assertEquals(HttpStatusCode.NotFound, client.get("/admin/api/unknown").status)
        }
    }
}
