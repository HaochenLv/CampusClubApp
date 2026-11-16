package com.campusclub.registrations

import com.campusclub.activities.ActivityDetails
import com.campusclub.activities.CreateActivityRequest
import com.campusclub.activities.ReviewOutcome
import com.campusclub.activities.ReviewRequest
import com.campusclub.activities.SubmitActivityRequest
import com.campusclub.admin.initializeAdmin
import com.campusclub.auth.SessionStore
import com.campusclub.clubs.ClubStatus
import com.campusclub.clubs.CreateClubRequest
import com.campusclub.data.AccountRepository
import com.campusclub.data.ActivityRepository
import com.campusclub.data.ClubRepository
import com.campusclub.data.Database
import com.campusclub.data.RegistrationRepository
import com.campusclub.http.ApiException
import com.campusclub.module
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RegistrationTest {
    @TempDir lateinit var directory: Path
    private val path get() = directory.resolve("registration.db")
    private val clock = MutableClock()
    private val sessions = SessionStore()
    private val firstStudent = "campus_session=${sessions.create(1)}"
    private val secondStudent = "campus_session=${sessions.create(2)}"
    private val teacher = "campus_session=${sessions.create(3)}"
    private lateinit var database: Database
    private lateinit var activities: ActivityRepository
    private lateinit var clubs: ClubRepository
    private lateinit var registrations: RegistrationRepository
    private var clubId = 0L
    private var activityId = 0L

    private val details = ActivityDetails(
        "Campus photo walk", "Explore campus together.", "Library entrance", 30,
        "2030-01-02T00:00:00Z", "2030-01-03T00:00:00Z",
        "2030-01-04T00:00:00Z", "2030-01-04T02:00:00Z", "Bring a camera or phone.",
    )

    private fun fixture(capacity: Int = 30) {
        AccountRepository(path)
        initializeAdmin(path)
        database = Database(path)
        clubs = ClubRepository(database)
        clubId = clubs.create(1, CreateClubRequest("Photography", 1, 3)).id
        activities = ActivityRepository(database, clock)
        val draft = activities.create(1, CreateActivityRequest(clubId, details.copy(capacity = capacity)))
        val version = draft.versions.first()
        activities.submit(1, draft.id, SubmitActivityRequest(version.id, version.revision))
        activities.decide(3, version.id, ReviewRequest(ReviewOutcome.APPROVE))
        activityId = draft.id
        registrations = RegistrationRepository(database, clock)
        clock.now = Instant.parse(details.registrationOpensAt)
    }

    private fun ApplicationTestBuilder.configureRegistration(capacity: Int = 30) {
        fixture(capacity)
        application { module(path, sessions, clock) }
    }

    private suspend fun ApplicationTestBuilder.send(
        path: String,
        cookie: String? = secondStudent,
        method: HttpMethod = HttpMethod.Get,
        origin: String? = null,
        fetchSite: String? = null,
    ): HttpResponse = client.request(path) {
        this.method = method
        if (cookie != null) header(HttpHeaders.Cookie, cookie)
        if (origin != null) header(HttpHeaders.Origin, origin)
        if (fetchSite != null) header("Sec-Fetch-Site", fetchSite)
    }

    private suspend fun HttpResponse.objectBody(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject
    private suspend fun HttpResponse.arrayBody(): JsonArray = Json.parseToJsonElement(bodyAsText()).jsonArray
    private fun JsonObject.long(name: String) = getValue(name).jsonPrimitive.long
    private fun JsonObject.int(name: String) = getValue(name).jsonPrimitive.int
    private fun JsonObject.boolean(name: String) = getValue(name).jsonPrimitive.boolean

    @Test fun `HTTP registration withdrawal and re-registration keep one seat and preserve history`() = testApplication {
        configureRegistration()
        val before = send("/api/v1/registrations/availability").arrayBody().single().jsonObject
        assertEquals("OPEN", before.getValue("status").jsonPrimitive.content)
        assertEquals(0, before.int("registeredCount"))
        assertTrue(before.boolean("canRegister"))
        assertEquals(JsonNull, before["registrationId"] ?: JsonNull)

        val created = send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post)
        assertEquals(HttpStatusCode.Created, created.status)
        val registration = created.objectBody()
        val id = registration.long("id")
        assertEquals(activityId, registration.getValue("activity").jsonObject.long("id"))
        assertTrue(registration.boolean("canWithdraw"))
        val duplicate = send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post)
        assertEquals(HttpStatusCode.OK, duplicate.status)
        assertEquals(id, duplicate.objectBody().long("id"))
        assertEquals(id, send("/api/v1/registrations/me").arrayBody().single().jsonObject.long("id"))

        val booked = send("/api/v1/registrations/availability").arrayBody().single().jsonObject
        assertEquals(1, booked.int("registeredCount"))
        assertEquals(29, booked.int("remainingPlaces"))
        assertEquals(id, booked.long("registrationId"))
        assertFalse(booked.boolean("canRegister"))
        assertTrue(booked.boolean("canWithdraw"))

        assertEquals(HttpStatusCode.NotFound, send("/api/v1/registrations/$id/withdraw", firstStudent, HttpMethod.Post).status)
        assertEquals(HttpStatusCode.NoContent, send("/api/v1/registrations/$id/withdraw", method = HttpMethod.Post).status)
        assertEquals(HttpStatusCode.NoContent, send("/api/v1/registrations/$id/withdraw", method = HttpMethod.Post).status)
        assertTrue(send("/api/v1/registrations/me").arrayBody().isEmpty())
        assertEquals(0, send("/api/v1/registrations/availability").arrayBody().single().jsonObject.int("registeredCount"))

        val again = send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post)
        assertEquals(HttpStatusCode.Created, again.status)
        assertNotEquals(id, again.objectBody().long("id"))
        database.read { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT status, COUNT(*) AS total FROM registrations GROUP BY status").use { rows ->
                    val counts = buildMap { while (rows.next()) put(rows.getString("status"), rows.getInt("total")) }
                    assertEquals(mapOf("REGISTERED" to 1, "WITHDRAWN" to 1), counts)
                }
            }
        }
    }

    @Test fun `full activity does not overbook and withdrawal makes its seat available`() = testApplication {
        configureRegistration(capacity = 1)
        val first = send("/api/v1/activities/$activityId/registrations", firstStudent, HttpMethod.Post)
        assertEquals(HttpStatusCode.Created, first.status)
        val id = first.objectBody().long("id")
        val full = send("/api/v1/registrations/availability").arrayBody().single().jsonObject
        assertEquals("FULL", full.getValue("status").jsonPrimitive.content)
        assertEquals(1, full.int("registeredCount"))
        assertEquals(0, full.int("remainingPlaces"))
        assertFalse(full.boolean("canRegister"))
        assertEquals(HttpStatusCode.Conflict, send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post).status)
        assertEquals(HttpStatusCode.OK, send("/api/v1/activities/$activityId/registrations", firstStudent, HttpMethod.Post).status)
        assertEquals(HttpStatusCode.NoContent, send("/api/v1/registrations/$id/withdraw", firstStudent, HttpMethod.Post).status)
        assertEquals(HttpStatusCode.Created, send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post).status)
        assertEquals(1, registrations.availability(2).single().registeredCount)
    }

    @Test fun `opening is inclusive and closing excludes new registration and active withdrawal`() = testApplication {
        configureRegistration()
        clock.now = Instant.parse(details.registrationOpensAt).minusMillis(1)
        val waiting = send("/api/v1/registrations/availability").arrayBody().single().jsonObject
        assertEquals("NOT_OPEN", waiting.getValue("status").jsonPrimitive.content)
        assertFalse(waiting.boolean("canRegister"))
        assertEquals(HttpStatusCode.Conflict, send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post).status)
        clock.now = Instant.parse(details.registrationOpensAt)
        val created = send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post)
        assertEquals(HttpStatusCode.Created, created.status)
        val id = created.objectBody().long("id")

        clock.now = Instant.parse(details.registrationClosesAt)
        val closed = send("/api/v1/registrations/availability").arrayBody().single().jsonObject
        assertEquals("CLOSED", closed.getValue("status").jsonPrimitive.content)
        assertFalse(closed.boolean("canRegister"))
        assertFalse(closed.boolean("canWithdraw"))
        assertEquals(HttpStatusCode.Conflict, send("/api/v1/activities/$activityId/registrations", firstStudent, HttpMethod.Post).status)
        assertEquals(HttpStatusCode.Conflict, send("/api/v1/registrations/$id/withdraw", method = HttpMethod.Post).status)
        // Retrying a previous success remains idempotent even after registration closes.
        val retry = send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post)
        assertEquals(HttpStatusCode.OK, retry.status)
        assertEquals(id, retry.objectBody().long("id"))
        clock.now = Instant.parse(details.endsAt).plusSeconds(1)
        val historical = send("/api/v1/registrations/me").arrayBody().single().jsonObject
        assertEquals(id, historical.long("id"))
        assertFalse(historical.boolean("canWithdraw"))
    }

    @Test fun `authentication student identity origin and ownership protect registration routes`() = testApplication {
        configureRegistration()
        for (endpoint in listOf("/api/v1/registrations/availability", "/api/v1/registrations/me")) {
            assertEquals(HttpStatusCode.Unauthorized, send(endpoint, cookie = null).status)
        }
        assertEquals(HttpStatusCode.Unauthorized, send("/api/v1/activities/$activityId/registrations", cookie = null, method = HttpMethod.Post).status)
        assertEquals(HttpStatusCode.Unauthorized, send("/api/v1/registrations/1/withdraw", cookie = null, method = HttpMethod.Post).status)
        assertEquals(HttpStatusCode.Forbidden, send("/api/v1/activities/$activityId/registrations", teacher, HttpMethod.Post).status)
        assertTrue(send("/api/v1/registrations/me", teacher).arrayBody().isEmpty())
        assertFalse(send("/api/v1/registrations/availability", teacher).arrayBody().single().jsonObject.boolean("canRegister"))
        assertEquals(HttpStatusCode.Forbidden, send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post, origin = "https://unrelated.example").status)
        assertEquals(HttpStatusCode.Forbidden, send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post, fetchSite = "cross-site").status)

        val own = send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post, origin = "http://127.0.0.1:8080")
        assertEquals(HttpStatusCode.Created, own.status)
        val id = own.objectBody().long("id")
        assertEquals(HttpStatusCode.Forbidden, send("/api/v1/registrations/$id/withdraw", teacher, HttpMethod.Post).status)
        assertEquals(HttpStatusCode.NotFound, send("/api/v1/registrations/$id/withdraw", firstStudent, HttpMethod.Post).status)
        assertEquals(HttpStatusCode.Forbidden, send("/api/v1/registrations/$id/withdraw", method = HttpMethod.Post, origin = "http://127.0.0.1:8081").status)
        assertEquals(id, registrations.mine(2).single().id)
        assertEquals("no-store", send("/api/v1/registrations/me").headers[HttpHeaders.CacheControl])
    }

    @Test fun `drafts pending review and inactive clubs cannot accept registrations`() = testApplication {
        configureRegistration()
        val draft = activities.create(1, CreateActivityRequest(clubId, details.copy(title = "Unpublished activity")))
        assertEquals(HttpStatusCode.NotFound, send("/api/v1/activities/${draft.id}/registrations", method = HttpMethod.Post).status)
        val version = draft.versions.first()
        activities.submit(1, draft.id, SubmitActivityRequest(version.id, version.revision))
        assertEquals(HttpStatusCode.NotFound, send("/api/v1/activities/${draft.id}/registrations", method = HttpMethod.Post).status)
        assertEquals(HttpStatusCode.NotFound, send("/api/v1/activities/99999/registrations", method = HttpMethod.Post).status)
        assertEquals(1, send("/api/v1/registrations/availability").arrayBody().size)

        val own = send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post)
        val id = own.objectBody().long("id")
        clubs.changeStatus(1, clubId, ClubStatus.INACTIVE)
        assertEquals(HttpStatusCode.NotFound, send("/api/v1/activities/$activityId/registrations", firstStudent, HttpMethod.Post).status)
        assertTrue(send("/api/v1/registrations/availability").arrayBody().isEmpty())
        assertEquals(id, send("/api/v1/registrations/me").arrayBody().single().jsonObject.long("id"))
        assertEquals("CANCELLED", send("/api/v1/registrations/me").arrayBody().single().jsonObject.getValue("status").jsonPrimitive.content)
        assertEquals(HttpStatusCode.Conflict, send("/api/v1/registrations/$id/withdraw", method = HttpMethod.Post).status)
    }

    @Test fun `suspended students cannot register or read registration records`() = testApplication {
        configureRegistration()
        database.transaction { connection ->
            connection.createStatement().use { it.executeUpdate("UPDATE app_users SET status='SUSPENDED' WHERE id=2") }
        }
        assertEquals(HttpStatusCode.Unauthorized, send("/api/v1/activities/$activityId/registrations", method = HttpMethod.Post).status)
        assertEquals(HttpStatusCode.Unauthorized, send("/api/v1/registrations/me").status)
        assertEquals(0, registrations.availability(1).single().registeredCount)
    }

    @Test fun `two students competing for the last place produce exactly one registration`() {
        fixture(capacity = 1)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val attempts = listOf(1L, 2L).map { userId ->
                executor.submit<Boolean> {
                    ready.countDown()
                    assertTrue(start.await(10, TimeUnit.SECONDS))
                    try {
                        registrations.register(userId, activityId)
                        true
                    } catch (exception: ApiException) {
                        assertEquals(HttpStatusCode.Conflict, exception.status)
                        false
                    }
                }
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            assertEquals(1, attempts.count { it.get(20, TimeUnit.SECONDS) })
            assertEquals(1, registrations.mine(1).size + registrations.mine(2).size)
            assertEquals(1, registrations.availability(1).single().registeredCount)
            assertEquals(0, registrations.availability(2).single().remainingPlaces)
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun `simultaneous duplicate clicks use one registration and one place`() {
        fixture(capacity = 1)
        val ready = CountDownLatch(6)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(6)
        try {
            val attempts = (1..6).map {
                executor.submit<Unit> {
                    ready.countDown()
                    assertTrue(start.await(10, TimeUnit.SECONDS))
                    registrations.register(2, activityId)
                    Unit
                }
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            attempts.forEach { it.get(20, TimeUnit.SECONDS) }
            assertEquals(1, registrations.mine(2).size)
            assertEquals(1, registrations.availability(2).single().registeredCount)
            database.read { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT COUNT(*) FROM registrations").use { rows ->
                        assertTrue(rows.next())
                        assertEquals(1, rows.getInt(1))
                    }
                }
            }
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun `database reopening preserves registration activity identity and club permissions`() {
        fixture()
        val user = AccountRepository(path).findUserById(2)
        val roles = clubs.listRoles(clubId)
        val activity = activities.published(activityId)
        registrations.register(2, activityId)
        val before = registrations.mine(2).single()
        val reopened = Database(path)
        val saved = RegistrationRepository(reopened, clock).mine(2).single()
        assertEquals(before, saved)
        assertEquals(user, AccountRepository(path).findUserById(2))
        assertEquals(roles, ClubRepository(reopened).listRoles(clubId))
        assertEquals(activity, ActivityRepository(reopened, clock).published(activityId))
        assertEquals(1, RegistrationRepository(reopened, clock).availability(2).single().registeredCount)
    }

    @Test fun `additive registration schema upgrade preserves existing published activities and users`() {
        fixture()
        val user = AccountRepository(path).findUserById(2)
        val roles = clubs.listRoles(clubId)
        val published = activities.published()
        // Simulate an existing M3 database before the new registration table exists.
        database.transaction { connection -> connection.createStatement().use { it.executeUpdate("DROP TABLE registrations") } }
        val upgraded = Database(path)
        assertEquals(user, AccountRepository(path).findUserById(2))
        assertEquals(roles, ClubRepository(upgraded).listRoles(clubId))
        assertEquals(published, ActivityRepository(upgraded, clock).published())
        assertTrue(RegistrationRepository(upgraded, clock).mine(2).isEmpty())
        RegistrationRepository(upgraded, clock).register(2, activityId)
        assertEquals(1, RegistrationRepository(upgraded, clock).mine(2).size)
    }

    private class MutableClock(@Volatile var now: Instant = Instant.parse("2030-01-01T00:00:00Z")) : Clock() {
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
    }
}
