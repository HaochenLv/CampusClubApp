package com.campusclub.clubs

import com.campusclub.auth.SessionStore
import com.campusclub.auth.requireUser
import com.campusclub.data.AccountRepository
import com.campusclub.data.ClubRepository
import com.campusclub.http.ApiException
import com.campusclub.http.positiveId
import com.campusclub.http.receiveJson
import com.campusclub.http.requireLocalOrigin
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Route.clubRoutes(accounts: AccountRepository, clubs: ClubRepository, sessions: SessionStore) {
    route("/api/v1") {
        get("/clubs") {
            call.requireUser(accounts, sessions)
            call.respond(withContext(Dispatchers.IO) { clubs.listClubs(activeOnly = true) })
        }
        get("/announcements") {
            call.requireUser(accounts, sessions)
            call.respond(withContext(Dispatchers.IO) { clubs.announcements() })
        }
        post("/clubs/{clubId}/announcements") {
            call.requireLocalOrigin(8080)
            val user = call.requireUser(accounts, sessions)
            val clubId = call.positiveId("clubId")
            val request = call.receiveJson<PublishAnnouncementRequest>()
            val announcement = withContext(Dispatchers.IO) { clubs.publishAnnouncement(user.id, clubId, request) }
            call.respond(HttpStatusCode.Created, announcement)
        }
        delete("/clubs/{clubId}/announcements/{announcementId}") {
            call.requireLocalOrigin(8080)
            val user = call.requireUser(accounts, sessions)
            val clubId = call.positiveId("clubId")
            val announcementId = call.positiveId("announcementId")
            withContext(Dispatchers.IO) { clubs.deleteAnnouncement(user.id, clubId, announcementId) }
            call.respond(HttpStatusCode.NoContent)
        }
        get("/users/me/roles") {
            val user = call.requireUser(accounts, sessions)
            call.respond(withContext(Dispatchers.IO) { clubs.memberships(user.id) })
        }
        get("/clubs/{clubId}/management") {
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("clubId")
            val result = withContext(Dispatchers.IO) {
                val club = clubs.findClub(id) ?: throw ApiException(HttpStatusCode.NotFound, "Club not found.")
                val roles = clubs.memberships(user.id).filter { it.clubId == id }.map { it.role }
                if (roles.isEmpty()) throw ApiException(HttpStatusCode.Forbidden, "You do not manage this club.")
                ClubManagement(club, roles)
            }
            call.respond(result)
        }
    }
}
