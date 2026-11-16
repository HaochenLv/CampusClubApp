package com.campusclub.activities

import com.campusclub.admin.initializeAdmin
import com.campusclub.auth.SessionStore
import com.campusclub.clubs.AssignRoleRequest
import com.campusclub.clubs.ClubRole
import com.campusclub.clubs.ClubStatus
import com.campusclub.clubs.CreateClubRequest
import com.campusclub.data.*
import com.campusclub.module
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ActivityWorkflowTest {
    @TempDir lateinit var directory: Path
    private val path get() = directory.resolve("test.db")
    private val clock = MutableClock()
    private val sessions = SessionStore()
    private lateinit var activities: ActivityRepository
    private lateinit var clubs: ClubRepository
    private val organiser = "campus_session=${sessions.create(1)}"
    private val student = "campus_session=${sessions.create(2)}"
    private val teacher = "campus_session=${sessions.create(3)}"
    private var clubId = 0L
    private var otherClub = 0L

    private val details = ActivityDetails("Campus photo walk", "Explore campus with your camera.", "Library entrance", 30,
        "2030-01-02T08:00:00+08:00", "2030-01-03T08:00:00+08:00", "2030-01-04T08:00:00+08:00", "2030-01-04T10:00:00+08:00", "Bring a camera.")

    private fun fixture() {
        AccountRepository(path); initializeAdmin(path)
        val database = Database(path)
        clubs = ClubRepository(database)
        clubId = clubs.create(1, CreateClubRequest("Photography", 1, 3)).id
        otherClub = clubs.create(1, CreateClubRequest("Music", 2, 3)).id
        activities = ActivityRepository(database, clock)
    }
    private fun ApplicationTestBuilder.configureWorkflow() {
        fixture()
        application { module(path, sessions, clock) }
    }
    private fun create() = activities.create(1, CreateActivityRequest(clubId, details))
    private fun submit(activity: ActivityWorkspace): ActivityWorkspace {
        val version = activity.versions.first()
        return activities.submit(1, activity.id, SubmitActivityRequest(version.id, version.revision))
    }
    private suspend fun ApplicationTestBuilder.send(path: String, cookie: String?, body: String? = null, method: HttpMethod = HttpMethod.Get): HttpResponse = client.request(path) {
        this.method = method
        if (cookie != null) header(HttpHeaders.Cookie, cookie)
        if (body != null) { contentType(ContentType.Application.Json); setBody(body) }
    }
    private fun expectFailure(reason: ActivityFailure, block: () -> Unit) {
        assertEquals(reason, assertFailsWith<ActivityException>(block = block).reason)
    }

    @Test fun `HTTP draft submit approve and student browse form a complete workflow`() = testApplication {
        configureWorkflow()
        val created = send("/api/v1/activities", organiser, Json.encodeToString(CreateActivityRequest(clubId, details)), HttpMethod.Post)
        assertEquals(HttpStatusCode.Created, created.status)
        val draft = Json.decodeFromString<ActivityWorkspace>(created.bodyAsText())
        assertEquals(ReviewStatus.DRAFT, draft.versions.first().status)
        assertEquals("[]", send("/api/v1/reviews/pending", teacher).bodyAsText())
        assertEquals("2030-01-04T00:00:00Z", draft.versions.first().details.startsAt)
        assertEquals("[]", send("/api/v1/activities", student).bodyAsText())
        assertEquals(HttpStatusCode.NotFound, send("/api/v1/activities/${draft.id}", student).status)
        assertEquals(HttpStatusCode.Forbidden, send("/api/v1/activities/${draft.id}/workspace", student).status)
        val version = draft.versions.first()
        val submitted = send("/api/v1/activities/${draft.id}/submit", organiser, Json.encodeToString(SubmitActivityRequest(version.id, version.revision)), HttpMethod.Post)
        assertEquals(HttpStatusCode.OK, submitted.status)
        assertEquals("[]", send("/api/v1/activities", student).bodyAsText())
        val pending = Json.decodeFromString<List<PendingReview>>(send("/api/v1/reviews/pending", teacher).bodyAsText())
        assertEquals(version.id, pending.single().version.id)
        val approved = send("/api/v1/reviews/${version.id}/decision", teacher, Json.encodeToString(ReviewRequest(ReviewOutcome.APPROVE, "Ready to publish.")), HttpMethod.Post)
        assertEquals(HttpStatusCode.OK, approved.status)
        assertEquals(ReviewStatus.APPROVED, Json.decodeFromString<ActivityVersion>(approved.bodyAsText()).status)
        val list = send("/api/v1/activities", student)
        assertEquals(draft.id, Json.decodeFromString<List<PublishedActivity>>(list.bodyAsText()).single().id)
        assertFalse(list.bodyAsText().contains("Ready to publish."))
        assertFalse(list.bodyAsText().contains("reviewerId"))
        assertEquals(HttpStatusCode.OK, send("/api/v1/activities/${draft.id}", student).status)
        assertEquals("[]", send("/api/v1/reviews/pending", teacher).bodyAsText())
        assertEquals("no-store", list.headers[HttpHeaders.CacheControl])
    }

    @Test fun `teacher organises and student reviews only after explicit submission`() = testApplication {
        configureWorkflow()
        clubs.revoke(1, clubId, 1, ClubRole.ORGANISER, "Club handover")
        clubs.revoke(1, clubId, 3, ClubRole.REVIEWER, "Club handover")
        clubs.grant(1, clubId, AssignRoleRequest(3, ClubRole.ORGANISER, "Club handover"))
        clubs.grant(1, clubId, AssignRoleRequest(1, ClubRole.REVIEWER, "Club handover"))

        val created = send("/api/v1/activities", teacher, Json.encodeToString(CreateActivityRequest(clubId, details)), HttpMethod.Post)
        assertEquals(HttpStatusCode.Created, created.status)
        val draft = Json.decodeFromString<ActivityWorkspace>(created.bodyAsText())
        val version = draft.versions.first()
        val saved = send("/api/v1/activities/${draft.id}/draft", teacher,
            Json.encodeToString(UpdateDraftRequest(version.id, version.revision, details.copy(startsAt="2030-01-04T14:35:00+08:00", endsAt="2030-01-04T16:45:00+08:00"))), HttpMethod.Put)
        assertEquals(HttpStatusCode.OK, saved.status)
        val updated = Json.decodeFromString<ActivityWorkspace>(saved.bodyAsText()).versions.first()
        assertEquals("2030-01-04T06:35:00Z", updated.details.startsAt)
        assertEquals("[]", send("/api/v1/reviews/pending", organiser).bodyAsText())
        assertEquals("[]", send("/api/v1/activities", student).bodyAsText())
        assertEquals(HttpStatusCode.Conflict, send("/api/v1/reviews/${updated.id}/decision", organiser,
            Json.encodeToString(ReviewRequest(ReviewOutcome.APPROVE)), HttpMethod.Post).status)

        assertEquals(HttpStatusCode.OK, send("/api/v1/activities/${draft.id}/submit", teacher,
            Json.encodeToString(SubmitActivityRequest(updated.id, updated.revision)), HttpMethod.Post).status)
        val pending = Json.decodeFromString<List<PendingReview>>(send("/api/v1/reviews/pending", organiser).bodyAsText())
        assertEquals(updated.id, pending.single().version.id)
        assertEquals("[]", send("/api/v1/reviews/pending", teacher).bodyAsText())
        assertEquals(HttpStatusCode.OK, send("/api/v1/reviews/${updated.id}/decision", organiser,
            Json.encodeToString(ReviewRequest(ReviewOutcome.APPROVE)), HttpMethod.Post).status)
        val published = Json.decodeFromString<List<PublishedActivity>>(send("/api/v1/activities", student).bodyAsText()).single()
        assertEquals(updated.details, published.details)
    }

    @Test fun `returned version is immutable and next draft preserves feedback and history`() = testApplication {
        configureWorkflow()
        val first = submit(create())
        val reviewed = activities.decide(3, first.versions.first().id, ReviewRequest(ReviewOutcome.REQUEST_CHANGES, "Move the meeting point."))
        assertTrue(activities.published().isEmpty())
        val nextResponse = send("/api/v1/activities/${first.id}/revisions", organiser, method=HttpMethod.Post)
        assertEquals(HttpStatusCode.Created, nextResponse.status)
        val next = Json.decodeFromString<ActivityWorkspace>(nextResponse.bodyAsText())
        assertEquals(2, next.versions.size)
        assertEquals(2, next.versions.first().versionNumber)
        assertEquals(reviewed, next.versions.last())
        val draft = next.versions.first()
        val edited = send("/api/v1/activities/${first.id}/draft", organiser,
            Json.encodeToString(UpdateDraftRequest(draft.id, draft.revision, details.copy(location="North gate"))), HttpMethod.Put)
        assertEquals(HttpStatusCode.OK, edited.status)
        val updated = Json.decodeFromString<ActivityWorkspace>(edited.bodyAsText())
        val pending = submit(updated)
        activities.decide(3, pending.versions.first().id, ReviewRequest(ReviewOutcome.APPROVE))
        val history = activities.workspace(1, first.id)
        assertEquals("Move the meeting point.", history.versions.last().review!!.comment)
        assertEquals("Library entrance", history.versions.last().details.location)
        assertEquals("North gate", activities.published(first.id).details.location)
        assertEquals(ReviewStatus.CHANGES_REQUESTED, history.versions.last().status)
    }

    @Test fun `stale saves and submissions cannot overwrite a newer draft`() {
        fixture()
        val draft = create(); val first = draft.versions.first()
        val saved = activities.updateDraft(1, draft.id, UpdateDraftRequest(first.id, first.revision, details.copy(title="Updated title")))
        expectFailure(ActivityFailure.CONFLICT) { activities.updateDraft(1, draft.id, UpdateDraftRequest(first.id, first.revision, details.copy(title="Stale title"))) }
        expectFailure(ActivityFailure.CONFLICT) { activities.submit(1, draft.id, SubmitActivityRequest(first.id, first.revision)) }
        val pending = submit(saved)
        expectFailure(ActivityFailure.CONFLICT) { activities.updateDraft(1, draft.id, UpdateDraftRequest(first.id, pending.versions.first().revision, details)) }
        expectFailure(ActivityFailure.CONFLICT) { submit(saved) }
        assertEquals("Updated title", activities.pending(3).single().version.details.title)
        assertEquals(1, activities.workspace(1, draft.id).versions.size)
    }

    @Test fun `rejected and approved versions cannot be revised or reviewed again in M3`() {
        fixture()
        for (decision in listOf(ReviewOutcome.REJECT, ReviewOutcome.APPROVE)) {
            val pending = submit(create()); val id = pending.versions.first().id
            activities.decide(3, id, ReviewRequest(decision, "Final decision."))
            expectFailure(ActivityFailure.CONFLICT) { activities.revise(1, pending.id) }
            expectFailure(ActivityFailure.CONFLICT) { activities.decide(3, id, ReviewRequest(ReviewOutcome.REQUEST_CHANGES, "Overwrite")) }
            assertEquals(decision, activities.workspace(1, pending.id).versions.first().review!!.decision)
        }
        assertEquals(1, activities.published().size)
    }

    @Test fun `invalid fields dates and payloads leave no partial activities`() = testApplication {
        configureWorkflow()
        for (invalid in listOf(
            details.copy(title=" "), details.copy(description=""), details.copy(location=""), details.copy(capacity=0),
            details.copy(capacity=10001), details.copy(requirements="x".repeat(2001)), details.copy(title="x".repeat(121)),
            details.copy(startsAt="2030-01-04T08:00"), details.copy(startsAt="not-a-date"),
            details.copy(registrationClosesAt=details.registrationOpensAt), details.copy(endsAt=details.startsAt),
            details.copy(startsAt=details.registrationClosesAt),
        )) {
            assertEquals(HttpStatusCode.BadRequest, send("/api/v1/activities", organiser, Json.encodeToString(CreateActivityRequest(clubId, invalid)), HttpMethod.Post).status)
        }
        for (invalid in listOf("{", "{}", """{"clubId":1,"details":null}""")) {
            assertEquals(HttpStatusCode.BadRequest, send("/api/v1/activities", organiser, invalid, HttpMethod.Post).status)
        }
        assertEquals(HttpStatusCode.UnsupportedMediaType, send("/api/v1/activities", organiser, method=HttpMethod.Post).status)
        assertTrue(activities.managed(1).isEmpty())
        Database(path).read { c -> c.createStatement().use { s -> s.executeQuery("SELECT COUNT(*) FROM activities").use { it.next(); assertEquals(0,it.getInt(1)) } } }
    }

    @Test fun `authentication origin and per-club authorisation protect every action`() = testApplication {
        configureWorkflow()
        val draft = create(); val version = draft.versions.first()
        assertEquals(HttpStatusCode.Unauthorized, send("/api/v1/activities", null).status)
        assertEquals(HttpStatusCode.Unauthorized, send("/api/v1/reviews/pending", null).status)
        for (cookie in listOf(student, teacher)) {
            assertEquals(HttpStatusCode.Forbidden, send("/api/v1/activities", cookie, Json.encodeToString(CreateActivityRequest(clubId, details)), HttpMethod.Post).status)
            assertEquals(HttpStatusCode.Forbidden, send("/api/v1/activities/${draft.id}/draft", cookie, Json.encodeToString(UpdateDraftRequest(version.id, version.revision, details)), HttpMethod.Put).status)
            assertEquals(HttpStatusCode.Forbidden, send("/api/v1/activities/${draft.id}/submit", cookie, Json.encodeToString(SubmitActivityRequest(version.id, version.revision)), HttpMethod.Post).status)
            assertEquals(HttpStatusCode.Forbidden, send("/api/v1/activities/${draft.id}/revisions", cookie, method=HttpMethod.Post).status)
        }
        assertEquals(HttpStatusCode.Forbidden, send("/api/v1/activities", organiser, Json.encodeToString(CreateActivityRequest(otherClub, details)), HttpMethod.Post).status)
        assertEquals("[]", send("/api/v1/activities/managed", student).bodyAsText())
        assertEquals("[]", send("/api/v1/reviews/pending", organiser).bodyAsText())
        submit(draft)
        assertEquals(HttpStatusCode.Forbidden, send("/api/v1/reviews/${version.id}/decision", organiser, Json.encodeToString(ReviewRequest(ReviewOutcome.APPROVE)), HttpMethod.Post).status)
        for (origin in listOf("http://127.0.0.1:8081", "https://elsewhere.example", "null")) {
            val response = client.post("/api/v1/reviews/${version.id}/decision") {
                header(HttpHeaders.Cookie, teacher); header(HttpHeaders.Origin, origin)
                contentType(ContentType.Application.Json); setBody(Json.encodeToString(ReviewRequest(ReviewOutcome.APPROVE)))
            }
            assertEquals(HttpStatusCode.Forbidden, response.status)
        }
        assertEquals(1, activities.pending(3).size)
    }

    @Test fun `role revocation suspension and inactive clubs affect existing sessions immediately`() = testApplication {
        configureWorkflow()
        val draft = create(); val pending = submit(draft)
        clubs.revoke(1, clubId, 3, ClubRole.REVIEWER, "Club handover")
        assertEquals("[]", send("/api/v1/reviews/pending", teacher).bodyAsText())
        assertEquals(HttpStatusCode.Forbidden, send("/api/v1/reviews/${pending.versions.first().id}/decision", teacher,
            Json.encodeToString(ReviewRequest(ReviewOutcome.APPROVE)), HttpMethod.Post).status)
        clubs.grant(1, clubId, AssignRoleRequest(3, ClubRole.REVIEWER, "Club handover"))
        clubs.changeStatus(1, clubId, ClubStatus.INACTIVE)
        expectFailure(ActivityFailure.FORBIDDEN) { activities.decide(3, pending.versions.first().id, ReviewRequest(ReviewOutcome.APPROVE)) }
        expectFailure(ActivityFailure.FORBIDDEN) { create() }
        assertEquals("[]", send("/api/v1/activities/managed", organiser).bodyAsText())
        clubs.changeStatus(1, clubId, ClubStatus.ACTIVE)
        expectFailure(ActivityFailure.CONFLICT) { activities.decide(3, pending.versions.first().id, ReviewRequest(ReviewOutcome.APPROVE)) }
        val replacement = submit(activities.revise(1, draft.id))
        activities.decide(3, replacement.versions.first().id, ReviewRequest(ReviewOutcome.APPROVE))
        clubs.changeStatus(1, clubId, ClubStatus.INACTIVE)
        assertEquals("[]", send("/api/v1/activities", student).bodyAsText())
        assertEquals(HttpStatusCode.Gone, send("/api/v1/activities/${draft.id}", student).status)
        Database(path).transaction { it.createStatement().use { s -> s.executeUpdate("UPDATE app_users SET status='SUSPENDED' WHERE id=3") } }
        assertEquals(HttpStatusCode.Unauthorized, send("/api/v1/reviews/pending", teacher).status)
    }

    @Test fun `submission and approval recheck the remaining registration window`() {
        fixture()
        val waiting = create(); val pending = submit(create())
        clock.now = Instant.parse("2030-01-03T00:00:00Z")
        expectFailure(ActivityFailure.CONFLICT) { submit(waiting) }
        expectFailure(ActivityFailure.CONFLICT) { activities.decide(3, pending.versions.first().id, ReviewRequest(ReviewOutcome.APPROVE)) }
        assertEquals(ReviewStatus.PENDING_REVIEW, activities.workspace(1, pending.id).versions.first().status)
        assertNull(activities.workspace(1, pending.id).versions.first().review)
        activities.decide(3, pending.versions.first().id, ReviewRequest(ReviewOutcome.REQUEST_CHANGES, "Use future dates."))
        assertTrue(activities.published().isEmpty())
    }

    @Test fun `changes and rejection require feedback while approval comment is optional`() = testApplication {
        configureWorkflow()
        val pending = submit(create()); val id = pending.versions.first().id
        for (decision in listOf(ReviewOutcome.REQUEST_CHANGES, ReviewOutcome.REJECT)) {
            assertEquals(HttpStatusCode.BadRequest, send("/api/v1/reviews/$id/decision", teacher, Json.encodeToString(ReviewRequest(decision, "  ")), HttpMethod.Post).status)
        }
        assertEquals(HttpStatusCode.BadRequest, send("/api/v1/reviews/$id/decision", teacher, Json.encodeToString(ReviewRequest(ReviewOutcome.APPROVE, "x".repeat(2001))), HttpMethod.Post).status)
        assertEquals(HttpStatusCode.BadRequest, send("/api/v1/reviews/$id/decision", teacher, """{"decision":"UNKNOWN"}""", HttpMethod.Post).status)
        assertEquals(HttpStatusCode.OK, send("/api/v1/reviews/$id/decision", teacher, """{"decision":"APPROVE"}""", HttpMethod.Post).status)
    }

    @Test fun `only one of two concurrent reviewers records a decision`() {
        fixture()
        Database(path).transaction { connection ->
            connection.createStatement().use {
                it.executeUpdate("INSERT INTO university_identities (id,account_type,campus_number,full_name,password_hash) VALUES (4,'TEACHER','T2002','Second Reviewer','unused-test-hash')")
                it.executeUpdate("INSERT INTO app_users (id,identity_id) VALUES (4,4)")
            }
        }
        clubs.grant(1, clubId, AssignRoleRequest(4, ClubRole.REVIEWER, "Club handover"))
        val pending = submit(create()); val versionId = pending.versions.first().id
        val executor = Executors.newFixedThreadPool(2)
        try {
            val gate = CountDownLatch(1)
            val results = listOf(3L, 4L).map { reviewer -> executor.submit<Int> {
                gate.await()
                try { activities.decide(reviewer, versionId, ReviewRequest(ReviewOutcome.APPROVE)); 200 }
                catch (e: ActivityException) { assertEquals(ActivityFailure.CONFLICT, e.reason); 409 }
            } }
            gate.countDown()
            assertEquals(listOf(200,409), results.map { it.get(10, TimeUnit.SECONDS) }.sorted())
        } finally { executor.shutdownNow() }
        assertEquals(versionId, activities.published().single().versionId)
        Database(path).read { c -> c.createStatement().use { s -> s.executeQuery("SELECT COUNT(*) FROM review_decisions").use { it.next(); assertEquals(1,it.getInt(1)) } } }
    }

    @Test fun `two organisers cannot submit or create revision twice`() {
        fixture()
        clubs.grant(1, clubId, AssignRoleRequest(2, ClubRole.ORGANISER, "Club handover"))
        val draft = create(); val version = draft.versions.first()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val gate = CountDownLatch(1)
            val results = listOf(1L, 2L).map { user -> executor.submit<Int> {
                gate.await()
                try { activities.submit(user, draft.id, SubmitActivityRequest(version.id, version.revision)); 200 }
                catch (e: ActivityException) { assertEquals(ActivityFailure.CONFLICT, e.reason); 409 }
            } }
            gate.countDown()
            assertEquals(listOf(200,409), results.map { it.get(10, TimeUnit.SECONDS) }.sorted())
        } finally { executor.shutdownNow() }
        activities.decide(3, version.id, ReviewRequest(ReviewOutcome.REQUEST_CHANGES,"Fix the location."))
        activities.revise(2,draft.id)
        expectFailure(ActivityFailure.CONFLICT) { activities.revise(1,draft.id) }
        assertEquals(2,activities.workspace(1,draft.id).versions.size)
    }

    @Test fun `publication and reviewed snapshots survive application restart`() {
        fixture()
        val first = submit(create())
        activities.decide(3, first.versions.first().id, ReviewRequest(ReviewOutcome.REQUEST_CHANGES,"Add details."))
        val next = submit(activities.revise(1, first.id))
        activities.decide(3, next.versions.first().id, ReviewRequest(ReviewOutcome.APPROVE))
        val expected = activities.workspace(1,first.id)
        val reopened = ActivityRepository(Database(path), clock)
        assertEquals(expected,reopened.workspace(1,first.id))
        testApplication {
            application { module(path, sessions, clock) }
            assertEquals(first.id,Json.decodeFromString<List<PublishedActivity>>(send("/api/v1/activities",student).bodyAsText()).single().id)
        }
        testApplication {
            application { module(path, clock=clock) }
            assertEquals(HttpStatusCode.Unauthorized,send("/api/v1/activities",student).status)
        }
    }

    @Test fun `schema upgrade preserves M2 accounts clubs roles and administrator`() {
        fixture()
        val database = Database(path)
        val user = AccountRepository(path).findUserById(1)
        val roles = clubs.listRoles(clubId)
        val admin = AdminRepository(database).findForLogin("admin")
        // Recreate the pre-M3 boundary with only the existing M2 tables and records.
        database.transaction { it.createStatement().use { s ->
            s.executeUpdate("DROP TABLE review_decisions")
            s.executeUpdate("DROP TABLE activity_versions")
            s.executeUpdate("DROP TABLE activities")
        } }
        val upgraded = Database(path)
        assertEquals(user,AccountRepository(path).findUserById(1))
        assertEquals(roles,ClubRepository(upgraded).listRoles(clubId))
        assertEquals(admin,AdminRepository(upgraded).findForLogin("admin"))
        assertTrue(ActivityRepository(upgraded).published().isEmpty())
    }

    @Test fun `publication failure rolls back decision and version status together`() {
        fixture()
        val pending = submit(create())
        val versionId = pending.versions.first().id
        Database(path).transaction { connection ->
            connection.createStatement().use {
                it.executeUpdate("""CREATE TRIGGER reject_test_publication BEFORE UPDATE OF published_version_id ON activities
                    BEGIN SELECT RAISE(ABORT, 'Simulated publication failure'); END""")
            }
        }
        assertFailsWith<java.sql.SQLException> { activities.decide(3, versionId, ReviewRequest(ReviewOutcome.APPROVE)) }
        val unchanged = activities.workspace(1, pending.id).versions.first()
        assertEquals(ReviewStatus.PENDING_REVIEW, unchanged.status)
        assertNull(unchanged.review)
        assertTrue(activities.published().isEmpty())
        Database(path).read { c -> c.createStatement().use { s ->
            s.executeQuery("SELECT COUNT(*) FROM review_decisions").use { it.next(); assertEquals(0, it.getInt(1)) }
        } }
    }

    private class MutableClock(var now: Instant = Instant.parse("2030-01-01T00:00:00Z")) : Clock() {
        override fun instant() = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
    }
}
