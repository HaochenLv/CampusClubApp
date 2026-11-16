package com.campusclub.activities

import com.campusclub.admin.initializeAdmin
import com.campusclub.auth.SessionStore
import com.campusclub.clubs.*
import com.campusclub.data.*
import com.campusclub.http.ApiException
import com.campusclub.module
import com.campusclub.notifications.MailOutbox
import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.sql.SQLException
import java.time.*
import kotlin.test.*

class CampusLifecycleTest {
    @TempDir lateinit var directory: Path
    private val path get() = directory.resolve("campus.db")
    private val clock = object : Clock() {
        var now = Instant.parse("2032-10-01T12:00:00Z")
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = fixed(now, zone)
    }
    private lateinit var db: Database
    private lateinit var clubs: ClubRepository
    private lateinit var activities: ActivityRepository
    private lateinit var bookings: RegistrationRepository
    private lateinit var notices: NotificationRepository
    private var club = 0L
    private var id = 0L
    private val details = ActivityDetails("Evening music", "Meet and play.", "Hall A", 3,
        "2032-10-01T11:00:00Z", "2032-10-03T12:00:00Z", "2032-10-04T12:00:00Z", "2032-10-04T14:00:00Z", "None")

    @BeforeEach fun setup() {
        AccountRepository(path)
        initializeAdmin(path)
        db = Database(path, mapOf("s2" to "student@example.test"))
        clubs = ClubRepository(db, clock)
        club = clubs.create(1, CreateClubRequest("Music", 1, 3)).id
        activities = ActivityRepository(db, clock)
        bookings = RegistrationRepository(db, clock)
        notices = NotificationRepository(db, clock)
        val draft = activities.create(1, CreateActivityRequest(club, details))
        id = draft.id
        activities.decide(3, submit(draft).id, ReviewRequest(ReviewOutcome.APPROVE))
    }

    private fun submit(draft: ActivityWorkspace): ActivityVersion {
        val latest = draft.versions.first()
        return activities.submit(1, draft.id, SubmitActivityRequest(latest.id,latest.revision)).versions.first()
    }

    private fun edit(fields: ActivityDetails, draft: ActivityWorkspace = activities.proposeEdit(1,id)): ActivityVersion {
        val version = draft.versions.first()
        return submit(activities.updateDraft(1, id, UpdateDraftRequest(version.id,version.revision,fields)))
    }

    private fun cancel(reason: String) {
        val entry = activities.published(id)
        activities.cancel(1,id,CancelRequest(entry.details.title,entry.versionId,reason))
    }

    @Test fun `published bookings retain the old venue through return and rejection until a new edit wins approval`() {
        val original = activities.published(id)
        val booking = bookings.register(2,id).registration
        val revision = edit(details.copy(location="Hall B"))
        assertEquals(original, activities.published(id))
        assertEquals(booking, bookings.mine(2).single())
        assertFailsWith<ActivityException> { activities.proposeEdit(1,id) }
        assertEquals(original.versionId, activities.pending(3).single().published!!.id)
        activities.decide(3,revision.id, ReviewRequest(ReviewOutcome.REQUEST_CHANGES,"Check access"))
        val returned = edit(details.copy(location="Hall C"),activities.revise(1,id))
        assertEquals("Check access", activities.pending(3).single().previous!!.review!!.comment)
        activities.decide(3,returned.id, ReviewRequest(ReviewOutcome.REJECT,"Unavailable"))
        assertEquals(original,activities.published(id))
        assertTrue(notices.list(2,false).isEmpty())
        val next = edit(details.copy(location="Hall D",capacity=5))
        activities.decide(3,next.id,ReviewRequest(ReviewOutcome.APPROVE))
        assertEquals("Hall D",bookings.mine(2).single().activity.details.location)
        assertEquals(booking.id,bookings.mine(2).single().id)
        assertEquals(4,bookings.availability(2).single().remainingPlaces)
        val message = notices.list(2,false).single()
        assertContains(message.message,"Hall D")
        assertFailsWith<ApiException> { notices.acknowledge(1,message.id) }
        notices.acknowledge(2,message.id)
        notices.acknowledge(2,message.id)
        assertTrue(notices.list(2,false).isEmpty())
        assertNotNull(NotificationRepository(Database(path),clock).list(2,true).single().acknowledgedAt)
        assertTrue(notices.list(1,false).isNotEmpty())
        assertFailsWith<ApiException> { bookings.register(1,id,original.versionId) }
    }

    @Test fun `bookings arriving during review determine whether the approved capacity starts a new round`() {
        val first = bookings.register(1,id).registration
        val open = clock.now.plusSeconds(600)
        val cut = edit(details.copy(capacity=1, registrationOpensAt=open.toString()))
        bookings.register(2,id)
        activities.decide(3,cut.id,ReviewRequest(ReviewOutcome.APPROVE))
        assertEquals("SUPERSEDED", bookings.mine(1).single().status)
        assertEquals(1,bookings.mine(1).single().round)
        assertEquals(3,bookings.mine(1).single().activity.details.capacity)
        assertEquals(0,bookings.availability(1).single().registeredCount)
        assertFailsWith<ApiException> { bookings.register(1,id) }
        assertFailsWith<ApiException> { bookings.withdraw(1,first.id) }
        assertEquals("RE_REGISTER",notices.list(2,false).single().kind)
        clock.now=open
        val second = bookings.register(2,id).registration
        assertEquals(2,second.round)
        assertEquals(second.id,bookings.register(2,id).registration.id)
        assertFailsWith<ApiException> { bookings.register(1,id) }
        assertEquals(listOf("SUPERSEDED","REGISTERED"),bookings.mine(2).map { it.status })
        assertEquals(listOf("s2"), activities.roster(1,id).participants.map { it.campusNumber })
        assertFailsWith<ActivityException> { activities.roster(2,id) }
    }

    @Test fun `failed shrink rolls back then a withdrawal before approval preserves the remaining booking`() {
        val one=bookings.register(1,id).registration
        val two=bookings.register(2,id).registration
        val cut=edit(details.copy(capacity=1))
        assertFailsWith<ActivityException> { activities.decide(3,cut.id,ReviewRequest(ReviewOutcome.APPROVE)) }
        assertEquals(2,bookings.availability(2).single().registeredCount)
        assertEquals(3,activities.published(id).details.capacity)
        assertEquals(ReviewStatus.PENDING_REVIEW,activities.pending(3).single().version.status)
        assertTrue(notices.list(2,false).isEmpty())
        bookings.withdraw(1,one.id)
        activities.decide(3,cut.id,ReviewRequest(ReviewOutcome.APPROVE))
        assertEquals(two.id,bookings.mine(2).single().id)
        assertEquals(1,bookings.mine(2).single().round)
        assertEquals(0,bookings.availability(2).single().remainingPlaces)
    }

    @Test fun `cancellation closes pending edits and registrations and requires the current published name and reason`() {
        bookings.register(2,id)
        val published = activities.published(id)
        val pending=edit(details.copy(title="Winter music"))
        for (bad in listOf(CancelRequest("Winter music",published.versionId,"Snow"),
            CancelRequest(details.title,pending.id,"Snow"),CancelRequest(details.title,published.versionId,"   "))) {
            assertFailsWith<ActivityException> { activities.cancel(1,id,bad) }
        }
        assertFailsWith<ActivityException> { activities.cancel(2,id,CancelRequest(details.title,published.versionId,"Snow")) }
        cancel("Hall closed")
        assertTrue(activities.pending(3).isEmpty())
        assertFailsWith<ActivityException> { activities.decide(3,pending.id,ReviewRequest(ReviewOutcome.APPROVE)) }
        assertTrue(bookings.availability(2).isEmpty())
        val saved=RegistrationRepository(Database(path),clock).mine(2).single()
        assertEquals("CANCELLED",saved.status); assertEquals("Hall closed",saved.cancelReason)
        assertFalse(saved.canWithdraw)
        assertEquals("CANCELLED",notices.list(2,false).single().kind)
        assertFailsWith<ApiException> { bookings.register(1,id) }
        assertFailsWith<ApiException> { bookings.withdraw(2,saved.id) }
        assertFailsWith<ActivityException> { activities.proposeEdit(1,id) }
    }

    @Test fun `a cancelled public activity link explains the reason to a student who never registered`() = testApplication {
        val sessions = SessionStore()
        application { module(path, sessions, clock) }
        val student = sessions.create(2)
        cancel("Venue unavailable")
        val response = client.get("/api/v1/activities/$id") { header(HttpHeaders.Cookie, "campus_session=$student") }
        assertEquals(HttpStatusCode.Gone, response.status)
        assertContains(response.bodyAsText(), details.title)
        assertContains(response.bodyAsText(), "Venue unavailable")
        assertTrue(bookings.mine(2).isEmpty())
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/activities/$id").status)
    }

    @Test fun `a club shutdown cancels only future published activities and cannot resurrect bookings or a pending submission`() {
        val draft = activities.create(1, CreateActivityRequest(club,details.copy(title="Future")))
        val second = submit(draft); activities.decide(3,second.id,ReviewRequest(ReviewOutcome.APPROVE))
        bookings.register(2,draft.id)
        bookings.register(2,id)
        val earlier = edit(details.copy(startsAt="2032-10-04T09:00:00Z", endsAt="2032-10-04T15:00:00Z"))
        activities.decide(3,earlier.id,ReviewRequest(ReviewOutcome.APPROVE))
        val third = activities.create(1,CreateActivityRequest(club,details.copy(title="Third")))
        val pending = submit(third)
        clock.now = Instant.parse("2032-10-04T10:00:00Z")
        clubs.changeStatus(1,club,ClubStatus.INACTIVE)
        clubs.changeStatus(1,club,ClubStatus.ACTIVE)
        assertEquals(id,activities.published().single().id)
        assertEquals(mapOf(id to "REGISTERED",draft.id to "CANCELLED"), bookings.mine(2).associate { it.activity.id to it.status })
        assertTrue(activities.pending(3).isEmpty())
        assertFailsWith<ActivityException> { activities.decide(3,pending.id,ReviewRequest(ReviewOutcome.APPROVE)) }
    }

    @Test fun `a failed notification write rolls back cancellation and mail transport failures leave bookings and notices committed`() {
        bookings.register(2,id)
        db.transaction { c -> c.createStatement().use { s ->
            s.executeUpdate("""CREATE TRIGGER fail_notice BEFORE INSERT ON notifications
                BEGIN SELECT RAISE(ABORT,'simulated unavailable write'); END""")
        } }
        assertFailsWith<SQLException> { cancel("Snow") }
        assertEquals("REGISTERED",bookings.mine(2).single().status)
        assertEquals(1,bookings.availability(1).single().registeredCount)
        db.transaction { c -> c.createStatement().use { it.executeUpdate("DROP TRIGGER fail_notice") } }
        cancel("Snow")
        val failed = MailOutbox(db,clock) { error("SMTP unavailable") }
        assertTrue(failed.deliverOne()); assertFalse(failed.deliverOne())
        assertEquals("CANCELLED",notices.list(2,false).single().kind)
        clock.now = clock.now.plusSeconds(31)
        val sent = mutableListOf<String>()
        val restarted = MailOutbox(Database(path),clock) { mail ->
            assertEquals(2,mail.attempt); assertContains(mail.body,"Snow"); sent.add(mail.recipient)
        }
        assertTrue(restarted.deliverOne()); assertFalse(restarted.deliverOne())
        assertEquals(listOf("student@example.test"),sent)
        assertEquals("CANCELLED",bookings.mine(2).single().status)
    }

    @Test fun `suspension followed by restore still invalidates idle old sessions and records both reasons`() = testApplication {
        val sessions = SessionStore()
        val idle = sessions.create(2)
        val access = AccountAdministration(db)
        bookings.register(2,id)
        application { module(path,sessions,clock) }
        suspend fun me(token: String) = client.get("/api/v1/users/me") { header(HttpHeaders.Cookie,"campus_session=$token") }.status
        assertEquals(HttpStatusCode.OK,me(idle))
        val suspend = AccountStatusChange("SUSPENDED","ACTIVE","s2","Temporary leave")
        assertFailsWith<ApiException> { access.changeStatus(1,2,suspend.copy(reason=" ")) }
        access.changeStatus(1,2,suspend)
        assertFailsWith<ApiException> { access.changeStatus(1,2,suspend) }
        access.changeStatus(1,2,AccountStatusChange("ACTIVE","SUSPENDED","s2","Returned"))
        assertEquals(HttpStatusCode.Unauthorized,me(idle))
        assertEquals("REGISTERED",bookings.mine(2).single().status)
        val loggedIn = client.post("/api/v1/auth/login") {
            contentType(ContentType.Application.Json); setBody("""{"accountType":"STUDENT","campusNumber":"s2","password":"123"}""")
        }
        assertEquals(HttpStatusCode.OK,loggedIn.status)
        assertEquals(HttpStatusCode.OK,client.get("/api/v1/users/me") {
            header(HttpHeaders.Cookie,loggedIn.headers[HttpHeaders.SetCookie]!!.substringBefore(';'))
        }.status)
        val rows=AdminRepository(db).auditLogs().filter { it.action == "ACCOUNT_STATUS_CHANGED" }
        assertEquals(2,rows.size)
        assertTrue(rows.all { it.target=="user:2" && it.adminId==1L })
        assertContains(rows.first().details,"before=SUSPENDED; after=ACTIVE; reason=Returned")
    }

    @Test fun `participation requirements can be completed in a draft and are mandatory for publication`() {
        val draft = activities.create(1,CreateActivityRequest(club,details.copy(description="",location="",requirements="",startsAt="",endsAt=""), allowIncomplete=true))
        assertEquals("", activities.workspace(1,draft.id).versions.first().details.startsAt)
        assertFailsWith<ActivityException> { submit(draft) }
        val noRequirements = activities.create(1,CreateActivityRequest(club,details.copy(requirements="")))
        assertFailsWith<ActivityException> { submit(noRequirements) }
        val v = draft.versions.first()
        val updated = activities.updateDraft(1,draft.id,UpdateDraftRequest(v.id,v.revision,details.copy(requirements="None")))
        assertEquals(ReviewStatus.PENDING_REVIEW,submit(updated).status)
    }

    @Test fun `review history contains only decided snapshots of currently assigned clubs`() {
        val proposed = edit(details.copy(location="Hall B"))
        assertTrue(activities.reviewHistory(2).isEmpty())
        val first = activities.reviewHistory(3).single()
        assertEquals("Hall A", first.version.details.location)
        assertEquals("Morgan Wu", first.version.review!!.reviewerName)
        activities.decide(3,proposed.id,ReviewRequest(ReviewOutcome.REJECT,"Hall B is unavailable"))
        val history = activities.reviewHistory(3)
        assertEquals(listOf(ReviewStatus.REJECTED,ReviewStatus.APPROVED),history.map { it.version.status })
        assertEquals("Hall B is unavailable",history.first().version.review!!.comment)
        clubs.revoke(1,club,3,ClubRole.REVIEWER,"Reviewer changed")
        assertTrue(activities.reviewHistory(3).isEmpty())
    }

    @Test fun `an M4 database with both withdrawn and active bookings upgrades twice without changing their IDs`() {
        val old = bookings.register(2,id).registration
        bookings.withdraw(2,old.id)
        val current = bookings.register(2,id).registration
        db.transaction { c -> c.createStatement().use { s ->
            s.executeUpdate("""CREATE TABLE legacy_bookings AS
                SELECT id,activity_id,student_id,status,registered_at,withdrawn_at FROM registrations""")
            s.executeUpdate("DROP TABLE registrations")
            s.executeUpdate("DROP TABLE registration_rounds")
            s.executeUpdate("ALTER TABLE legacy_bookings RENAME TO registrations")
        } }
        repeat(2) {
            val upgraded=Database(path)
            assertEquals(current,RegistrationRepository(upgraded,clock).mine(2).single())
            upgraded.read { c -> c.createStatement().use { s ->
                s.executeQuery("PRAGMA foreign_key_check").use { assertFalse(it.next()) }
                s.executeQuery("SELECT status FROM registrations WHERE id=${old.id}").use { assertTrue(it.next()); assertEquals("WITHDRAWN",it.getString(1)) }
                s.executeQuery("SELECT count(*) FROM registration_rounds").use { it.next(); assertEquals(1,it.getInt(1)) }
            } }
        }
    }
}
