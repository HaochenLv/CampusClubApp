package com.campusclub.http

import com.campusclub.activities.ActivityException
import com.campusclub.activities.ActivityFailure
import com.campusclub.auth.ErrorResponse
import com.campusclub.auth.SessionStore
import com.campusclub.clubs.ClubException
import com.campusclub.clubs.FailureReason
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.*
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.*
import io.ktor.server.response.*

class ApiException(val status: HttpStatusCode, message: String) : RuntimeException(message)

fun Application.configureHttp() {
    install(ContentNegotiation) { json() }
    install(StatusPages) {
        exception<ApiException> { call, cause -> call.respond(cause.status, ErrorResponse(cause.message!!)) }
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid request body."))
        }
        exception<ActivityException> { call, cause ->
            val status = when (cause.reason) {
                ActivityFailure.INVALID_INPUT -> HttpStatusCode.BadRequest
                ActivityFailure.UNAUTHENTICATED -> HttpStatusCode.Unauthorized
                ActivityFailure.FORBIDDEN -> HttpStatusCode.Forbidden
                ActivityFailure.NOT_FOUND -> HttpStatusCode.NotFound
                ActivityFailure.CANCELLED -> HttpStatusCode.Gone
                ActivityFailure.CONFLICT -> HttpStatusCode.Conflict
            }
            call.respond(status, ErrorResponse(cause.message!!))
        }
        exception<ClubException> { call, cause ->
            val status = when (cause.reason) {
                FailureReason.INVALID_INPUT -> HttpStatusCode.BadRequest
                FailureReason.NOT_FOUND -> HttpStatusCode.NotFound
                FailureReason.CONFLICT -> HttpStatusCode.Conflict
            }
            call.respond(status, ErrorResponse(cause.message!!))
        }
    }
    intercept(ApplicationCallPipeline.Call) {
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.response.header("X-Content-Type-Options", "nosniff")
        call.response.header("Referrer-Policy", "same-origin")
        call.response.header("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
    }
}

suspend inline fun <reified T : Any> ApplicationCall.receiveJson(): T {
    if (request.contentType().withoutParameters() != ContentType.Application.Json) {
        throw ApiException(HttpStatusCode.UnsupportedMediaType, "Send an application/json body.")
    }
    return receive<T>()
}

suspend fun ApplicationCall.acceptLocalOrigin(port: Int = 8080): Boolean {
    return try {
        requireLocalOrigin(port)
        true
    } catch (exception: ApiException) {
        respond(exception.status, ErrorResponse(exception.message!!))
        false
    }
}

fun ApplicationCall.requireLocalOrigin(port: Int) {
    val origin = request.headers[HttpHeaders.Origin]
    val extraOrigins = if (port == 8080) {
        System.getenv("CAMPUS_CLUB_ALLOWED_ORIGINS").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    } else emptyList()
    // LAN access is opt-in for ordinary users; admin origins remain local only.
    val allowed = setOf("http://127.0.0.1:$port", "http://localhost:$port") + extraOrigins
    if ((origin != null && origin !in allowed) || request.headers["Sec-Fetch-Site"] == "cross-site") {
        throw ApiException(HttpStatusCode.Forbidden, "Cross-origin requests are not allowed.")
    }
}

fun ApplicationCall.setSessionCookie(name: String, token: String, path: String = "/", clear: Boolean = false) {
    response.cookies.append(Cookie(
        name = name, value = token, path = path,
        maxAge = if (clear) 0 else SessionStore.LIFETIME_SECONDS,
        httpOnly = true, secure = false, // Local HTTP only; enable Secure when introducing HTTPS.
        extensions = mapOf("SameSite" to "Strict"),
    ))
}

fun ApplicationCall.positiveId(name: String): Long = parameters[name]?.toLongOrNull()?.takeIf { it > 0 }
    ?: throw ApiException(HttpStatusCode.BadRequest, "Invalid $name.")
