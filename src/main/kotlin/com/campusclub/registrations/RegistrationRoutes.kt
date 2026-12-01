package com.campusclub.registrations

import com.campusclub.auth.SessionStore
import com.campusclub.auth.requireUser
import com.campusclub.data.AccountRepository
import com.campusclub.data.RegistrationRepository
import com.campusclub.data.ReminderRepository
import com.campusclub.http.positiveId
import com.campusclub.http.receiveJson
import com.campusclub.http.requireLocalOrigin
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Route.registrationRoutes(accounts: AccountRepository, registrations: RegistrationRepository, reminders: ReminderRepository, sessions: SessionStore) {
    route("/api/v1") {
        get("/registrations/availability") {
            val user = call.requireUser(accounts, sessions)
            call.respond(withContext(Dispatchers.IO) { registrations.availability(user.id) })
        }
        get("/registrations/me") {
            val user = call.requireUser(accounts, sessions)
            call.respond(withContext(Dispatchers.IO) { registrations.mine(user.id) })
        }
        put("/registrations/{registrationId}/reminder") {
            call.requireLocalOrigin(8080)
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("registrationId")
            val request = call.receiveJson<ReminderSetting>()
            call.respond(withContext(Dispatchers.IO) { reminders.set(user.id, id, request.remindAt) })
        }
        post("/activities/{activityId}/registrations") {
            call.requireLocalOrigin(8080)
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("activityId")
            val expected = call.request.queryParameters["version"]?.let {
                it.toLongOrNull()?.takeIf { value -> value > 0 }
                    ?: throw com.campusclub.http.ApiException(HttpStatusCode.BadRequest, "Invalid activity version.")
            }
            val result = withContext(Dispatchers.IO) { registrations.register(user.id, id, expected) }
            call.respond(if (result.created) HttpStatusCode.Created else HttpStatusCode.OK, result.registration)
        }
        post("/registrations/{registrationId}/withdraw") {
            call.requireLocalOrigin(8080)
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("registrationId")
            withContext(Dispatchers.IO) { registrations.withdraw(user.id, id) }
            call.respond(HttpStatusCode.NoContent)
        }
    }
}
