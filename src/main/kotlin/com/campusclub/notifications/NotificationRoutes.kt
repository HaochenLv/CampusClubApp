package com.campusclub.notifications

import com.campusclub.auth.SessionStore
import com.campusclub.auth.requireUser
import com.campusclub.data.AccountRepository
import com.campusclub.data.NotificationRepository
import com.campusclub.http.positiveId
import com.campusclub.http.requireLocalOrigin
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Route.notificationRoutes(accounts: AccountRepository, notices: NotificationRepository, sessions: SessionStore) {
    route("/api/v1/notifications") {
        get("/me") {
            val user = call.requireUser(accounts, sessions)
            val history = call.request.queryParameters["history"] == "true"
            call.respond(withContext(Dispatchers.IO) { notices.list(user.id, history) })
        }
        post("/{id}/acknowledge") {
            call.requireLocalOrigin(8080)
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("id")
            withContext(Dispatchers.IO) { notices.acknowledge(user.id, id) }
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
