package com.campusclub.auth

import com.campusclub.data.AccountRepository
import com.campusclub.http.ApiException
import com.campusclub.http.acceptLocalOrigin
import com.campusclub.http.setSessionCookie
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.request.contentType
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SESSION_COOKIE = "campus_session"
private val campusNumberPattern = Regex("[a-z0-9]{1,32}")

fun Route.authRoutes(accounts: AccountRepository, sessions: SessionStore) {
    // Unknown accounts still perform a password hash check and use the same error response.
    val dummyHash = PasswordHasher.hash("UnknownAccountPlaceholder")

    route("/api/v1") {
        post("/auth/login") {
            call.response.header(HttpHeaders.CacheControl, "no-store")
            if (!call.acceptLocalOrigin()) return@post
            if (call.request.contentType().withoutParameters() != ContentType.Application.Json) {
                call.respond(HttpStatusCode.UnsupportedMediaType, ErrorResponse("Send an application/json body."))
                return@post
            }
            val request = try {
                call.receive<LoginRequest>()
            } catch (_: BadRequestException) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid login request."))
                return@post
            }
            val campusNumber = request.campusNumber.trim().lowercase()
            if (!campusNumberPattern.matches(campusNumber) || request.password.length !in 1..128) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid login request."))
                return@post
            }

            // JDBC blocks a thread; keep database work away from the server's request threads.
            val account = withContext(Dispatchers.IO) {
                accounts.findForLogin(request.accountType, campusNumber)
            }
            val passwordMatches = withContext(Dispatchers.Default) {
                PasswordHasher.verify(request.password, account?.passwordHash ?: dummyHash)
            }
            if (account == null || !passwordMatches) {
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Invalid credentials."))
                return@post
            }
            if (account.profile.status != "ACTIVE") {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("Account is suspended."))
                return@post
            }

            // Each successful login replaces this browser's previous session identifier.
            sessions.invalidate(call.request.cookies[SESSION_COOKIE])
            call.setSessionCookie(SESSION_COOKIE, sessions.create(account.profile.id, account.profile.sessionEpoch))
            call.respond(HttpStatusCode.OK, account.profile)
        }

        get("/users/me") {
            call.response.header(HttpHeaders.CacheControl, "no-store")
            val user = call.requireUser(accounts, sessions)
            call.respond(user)
        }

        post("/auth/logout") {
            call.response.header(HttpHeaders.CacheControl, "no-store")
            if (!call.acceptLocalOrigin()) return@post
            // Removing the server record also rejects replay of a copied, old cookie.
            sessions.invalidate(call.request.cookies[SESSION_COOKIE])
            call.setSessionCookie(SESSION_COOKIE, "", clear = true)
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

// Check account status on every protected request, even when the session is still valid.
suspend fun ApplicationCall.requireUser(accounts: AccountRepository, sessions: SessionStore): UserProfile {
    val token = request.cookies[SESSION_COOKIE]
    val id = sessions.findUserId(token)
    val user = id?.let { withContext(Dispatchers.IO) { accounts.findUserById(it) } }
    if (user == null || user.status != "ACTIVE" || !sessions.matchesEpoch(token, user.sessionEpoch)) {
        sessions.invalidate(token)
        if (token != null) setSessionCookie(SESSION_COOKIE, "", clear = true)
        throw ApiException(HttpStatusCode.Unauthorized, "Authentication required.")
    }
    return user
}
