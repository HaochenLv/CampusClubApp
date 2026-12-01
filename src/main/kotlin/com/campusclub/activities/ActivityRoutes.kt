package com.campusclub.activities

import com.campusclub.auth.SessionStore
import com.campusclub.auth.requireUser
import com.campusclub.data.AccountRepository
import com.campusclub.data.ActivityRepository
import com.campusclub.http.positiveId
import com.campusclub.http.receiveJson
import com.campusclub.http.requireLocalOrigin
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.request.httpMethod
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val ActivityWriteOrigin = createRouteScopedPlugin("ActivityWriteOrigin") {
    onCall { call -> if (call.request.httpMethod != HttpMethod.Get) call.requireLocalOrigin(8080) }
}

fun Route.activityRoutes(accounts: AccountRepository, activities: ActivityRepository, sessions: SessionStore) {
    route("/api/v1") {
        install(ActivityWriteOrigin)
        get("/activities") {
            call.requireUser(accounts, sessions)
            call.respond(withContext(Dispatchers.IO) { activities.published() })
        }
        get("/activities/{activityId}") {
            call.requireUser(accounts, sessions)
            val id = call.positiveId("activityId")
            call.respond(withContext(Dispatchers.IO) { activities.published(id) })
        }
        post("/activities") {
            val user = call.requireUser(accounts, sessions)
            val request = call.receiveJson<CreateActivityRequest>()
            call.respond(HttpStatusCode.Created, withContext(Dispatchers.IO) { activities.create(user.id, request) })
        }
        get("/activities/managed") {
            val user = call.requireUser(accounts, sessions)
            call.respond(withContext(Dispatchers.IO) { activities.managed(user.id) })
        }
        get("/activities/{activityId}/workspace") {
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("activityId")
            call.respond(withContext(Dispatchers.IO) { activities.workspace(user.id, id) })
        }
        put("/activities/{activityId}/draft") {
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("activityId")
            val request = call.receiveJson<UpdateDraftRequest>()
            call.respond(withContext(Dispatchers.IO) { activities.updateDraft(user.id, id, request) })
        }
        delete("/activities/{activityId}/draft") {
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("activityId")
            val request = call.receiveJson<DeleteDraftRequest>()
            withContext(Dispatchers.IO) { activities.deleteDraft(user.id, id, request) }
            call.respond(HttpStatusCode.NoContent)
        }
        post("/activities/{activityId}/submit") {
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("activityId")
            val request = call.receiveJson<SubmitActivityRequest>()
            call.respond(withContext(Dispatchers.IO) { activities.submit(user.id, id, request) })
        }
        post("/activities/{activityId}/revisions") {
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("activityId")
            call.respond(HttpStatusCode.Created, withContext(Dispatchers.IO) { activities.revise(user.id, id) })
        }
        post("/activities/{activityId}/edits") {
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("activityId")
            call.respond(HttpStatusCode.Created, withContext(Dispatchers.IO) { activities.proposeEdit(user.id, id) })
        }
        post("/activities/{activityId}/cancel") {
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("activityId")
            val request = call.receiveJson<CancelRequest>()
            withContext(Dispatchers.IO) { activities.cancel(user.id, id, request) }
            call.respond(HttpStatusCode.NoContent)
        }
        delete("/activities/{activityId}") {
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("activityId")
            val request = call.receiveJson<RemoveActivityRequest>()
            withContext(Dispatchers.IO) { activities.remove(user.id, id, request) }
            call.respond(HttpStatusCode.NoContent)
        }
        get("/activities/{activityId}/participants") {
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("activityId")
            call.respond(withContext(Dispatchers.IO) { activities.roster(user.id, id) })
        }
        get("/reviews/pending") {
            val user = call.requireUser(accounts, sessions)
            call.respond(withContext(Dispatchers.IO) { activities.pending(user.id) })
        }
        get("/reviews/history") {
            val user = call.requireUser(accounts, sessions)
            call.respond(withContext(Dispatchers.IO) { activities.reviewHistory(user.id) })
        }
        post("/reviews/{versionId}/decision") {
            val user = call.requireUser(accounts, sessions)
            val id = call.positiveId("versionId")
            val request = call.receiveJson<ReviewRequest>()
            call.respond(withContext(Dispatchers.IO) { activities.decide(user.id, id, request) })
        }
    }
}
