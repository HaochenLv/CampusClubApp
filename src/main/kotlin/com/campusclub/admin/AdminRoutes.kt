package com.campusclub.admin

import com.campusclub.activities.RemoveActivityRequest
import com.campusclub.auth.ErrorResponse
import com.campusclub.auth.PasswordHasher
import com.campusclub.auth.SessionStore
import com.campusclub.clubs.*
import com.campusclub.data.*
import com.campusclub.http.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.httpMethod
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ADMIN_COOKIE = "campus_admin_session"
private val AdminOriginCheck = createRouteScopedPlugin("AdminOriginCheck") {
    onCall { call ->
        if (call.request.httpMethod != HttpMethod.Get) call.requireLocalOrigin(8081)
    }
}

fun Route.adminRoutes(admins: AdminRepository, accounts: AccountRepository, clubs: ClubRepository, sessions: SessionStore,
                      access: AccountAdministration, activities: ActivityRepository) {
    val dummyHash = PasswordHasher.hash("UnknownAdminPlaceholder")
    route("/admin/api") {
        // Cookies ignore port boundaries, so every write checks this listener's own origin.
        install(AdminOriginCheck)
        post("/auth/login") {
            val request = call.receiveJson<AdminLoginRequest>()
            if (request.username.length !in 1..64 || request.password.length !in 1..128) {
                throw ApiException(HttpStatusCode.BadRequest, "Invalid login request.")
            }
            val admin = withContext(Dispatchers.IO) { admins.findForLogin(request.username) }
            val valid = withContext(Dispatchers.Default) { PasswordHasher.verify(request.password, admin?.passwordHash ?: dummyHash) }
            if (admin == null || !valid) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid credentials."))
                return@post
            }
            withContext(Dispatchers.IO) { admins.audit(admin.profile.id, "ADMIN_LOGIN") }
            sessions.invalidate(call.request.cookies[ADMIN_COOKIE])
            call.setSessionCookie(ADMIN_COOKIE, sessions.create(admin.profile.id), path = "/admin")
            call.respond(admin.profile)
        }
        post("/auth/logout") {
            val token = call.request.cookies[ADMIN_COOKIE]
            val id = sessions.findUserId(token)
            if (id != null) withContext(Dispatchers.IO) { admins.audit(id, "ADMIN_LOGOUT") }
            sessions.invalidate(token)
            call.setSessionCookie(ADMIN_COOKIE, "", path = "/admin", clear = true)
            call.respond(HttpStatusCode.NoContent)
        }
        get("/auth/me") { call.respond(call.requireAdmin(admins, sessions)) }
        get("/users") {
            call.requireAdmin(admins, sessions)
            call.respond(withContext(Dispatchers.IO) { accounts.listUsers() })
        }
        get("/accounts") {
            call.requireAdmin(admins, sessions)
            call.respond(withContext(Dispatchers.IO) { access.directory() })
        }
        get("/activities") {
            call.requireAdmin(admins, sessions)
            call.respond(withContext(Dispatchers.IO) { access.activities() })
        }
        delete("/activities/{activityId}") {
            val admin = call.requireAdmin(admins, sessions)
            val id = call.positiveId("activityId")
            val request = call.receiveJson<RemoveActivityRequest>()
            withContext(Dispatchers.IO) { activities.removeAsAdmin(admin.id, id, request) }
            call.respond(HttpStatusCode.NoContent)
        }
        patch("/users/{userId}/status") {
            val admin = call.requireAdmin(admins, sessions)
            val id = call.positiveId("userId")
            val request = call.receiveJson<AccountStatusChange>()
            withContext(Dispatchers.IO) { access.changeStatus(admin.id, id, request) }
            call.respond(HttpStatusCode.NoContent)
        }
        get("/clubs") {
            call.requireAdmin(admins, sessions)
            call.respond(withContext(Dispatchers.IO) { clubs.listClubs() })
        }
        post("/clubs") {
            val admin = call.requireAdmin(admins, sessions)
            val request = call.receiveJson<CreateClubRequest>()
            call.respond(HttpStatusCode.Created, withContext(Dispatchers.IO) { clubs.create(admin.id, request) })
        }
        get("/clubs/{clubId}/roles") {
            call.requireAdmin(admins, sessions)
            val id = call.positiveId("clubId")
            call.respond(withContext(Dispatchers.IO) { clubs.listRoles(id) })
        }
        post("/clubs/{clubId}/roles") {
            val admin = call.requireAdmin(admins, sessions)
            val id = call.positiveId("clubId")
            val request = call.receiveJson<AssignRoleRequest>()
            call.respond(HttpStatusCode.Created, withContext(Dispatchers.IO) { clubs.grant(admin.id, id, request) })
        }
        delete("/clubs/{clubId}/roles/{userId}/{role}") {
            val admin = call.requireAdmin(admins, sessions)
            val clubId = call.positiveId("clubId")
            val userId = call.positiveId("userId")
            val role = ClubRole.entries.find { it.name == call.parameters["role"] }
                ?: throw ApiException(HttpStatusCode.BadRequest, "Invalid role.")
            val reason = call.receiveJson<ReasonRequest>().reason
            withContext(Dispatchers.IO) { clubs.revoke(admin.id, clubId, userId, role, reason) }
            call.respond(HttpStatusCode.NoContent)
        }
        patch("/clubs/{clubId}/status") {
            val admin = call.requireAdmin(admins, sessions)
            val id = call.positiveId("clubId")
            val request = call.receiveJson<ChangeClubStatusRequest>()
            call.respond(withContext(Dispatchers.IO) { clubs.changeStatus(admin.id, id, request.status) })
        }
        get("/announcements") {
            call.requireAdmin(admins, sessions)
            call.respond(withContext(Dispatchers.IO) { clubs.announcements(activeOnly = false) })
        }
        delete("/announcements/{announcementId}") {
            val admin = call.requireAdmin(admins, sessions)
            val announcementId = call.positiveId("announcementId")
            withContext(Dispatchers.IO) { clubs.deleteAnnouncementAsAdmin(admin.id, announcementId) }
            call.respond(HttpStatusCode.NoContent)
        }
        get("/audit-logs") {
            call.requireAdmin(admins, sessions)
            call.respond(withContext(Dispatchers.IO) { admins.auditLogs() })
        }
    }
}

private suspend fun ApplicationCall.requireAdmin(admins: AdminRepository, sessions: SessionStore): AdminProfile {
    val token = request.cookies[ADMIN_COOKIE]
    val id = sessions.findUserId(token)
    val admin = id?.let { withContext(Dispatchers.IO) { admins.findById(it) } }
    if (admin == null) {
        sessions.invalidate(token)
        if (token != null) setSessionCookie(ADMIN_COOKIE, "", path = "/admin", clear = true)
        throw ApiException(HttpStatusCode.Unauthorized, "Administrator authentication required.")
    }
    return admin
}
