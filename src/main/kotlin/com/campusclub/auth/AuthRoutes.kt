package com.campusclub.auth

import com.campusclub.data.AccountRepository
import io.ktor.http.ContentType
import io.ktor.http.Cookie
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
private val campusNumberPattern = Regex("[A-Z0-9]{1,32}")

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
            if (!campusNumberPattern.matches(request.campusNumber) || request.password.length !in 1..128) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid login request."))
                return@post
            }

            // JDBC blocks a thread; keep database work away from the server's request threads.
            val account = withContext(Dispatchers.IO) {
                accounts.findForLogin(request.accountType, request.campusNumber)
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
            call.setSessionCookie(sessions.create(account.profile.id))
            call.respond(HttpStatusCode.OK, account.profile)
        }

        get("/users/me") {
            call.response.header(HttpHeaders.CacheControl, "no-store")
            val token = call.request.cookies[SESSION_COOKIE]
            val userId = sessions.findUserId(token)
            val user = userId?.let { withContext(Dispatchers.IO) { accounts.findUserById(it) } }
            if (user == null || user.status != "ACTIVE") {
                sessions.invalidate(token)
                if (token != null) call.setSessionCookie("", clear = true)
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Authentication required."))
                return@get
            }
            call.respond(user)
        }

        post("/auth/logout") {
            call.response.header(HttpHeaders.CacheControl, "no-store")
            if (!call.acceptLocalOrigin()) return@post
            // Removing the server record also rejects replay of a copied, old cookie.
            sessions.invalidate(call.request.cookies[SESSION_COOKIE])
            call.setSessionCookie("", clear = true)
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

private fun ApplicationCall.setSessionCookie(token: String, clear: Boolean = false) {
    response.cookies.append(
        Cookie(
            name = SESSION_COOKIE,
            value = token,
            maxAge = if (clear) 0 else SessionStore.LIFETIME_SECONDS,
            path = "/",
            httpOnly = true,
            // M1 runs over local HTTP. HTTPS deployment must use a Secure cookie.
            secure = false,
            extensions = mapOf("SameSite" to "Strict"),
        ),
    )
}

private suspend fun ApplicationCall.acceptLocalOrigin(): Boolean {
    val origin = request.headers[HttpHeaders.Origin]
    val allowedOrigins = setOf("http://127.0.0.1:8080", "http://localhost:8080")
    if ((origin != null && origin !in allowedOrigins) || request.headers["Sec-Fetch-Site"] == "cross-site") {
        respond(HttpStatusCode.Forbidden, ErrorResponse("Cross-origin requests are not allowed."))
        return false
    }
    return true
}
