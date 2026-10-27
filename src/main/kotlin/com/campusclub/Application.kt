package com.campusclub

import com.campusclub.auth.SessionStore
import com.campusclub.auth.authRoutes
import com.campusclub.data.AccountRepository
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import java.nio.file.Path

fun main() {
    // Bind to the loopback address so the server is accessible only on this Mac.
    embeddedServer(
        factory = Netty,
        host = "127.0.0.1",
        port = 8080,
        module = { module() },
    ).start(wait = true)
}

// Both the real server and the test application use the same route configuration.
fun Application.module(
    databasePath: Path = Path.of(System.getenv("CAMPUS_CLUB_DB") ?: "data/campus_club.db"),
    sessions: SessionStore = SessionStore(),
) {
    val accounts = AccountRepository(databasePath)
    install(ContentNegotiation) {
        json()
    }

    routing {
        get("/health") {
            // This fixed response only confirms that the server can handle requests.
            call.respondText(
                text = """{"status":"ok"}""",
                contentType = ContentType.Application.Json,
                status = HttpStatusCode.OK,
            )
        }
        authRoutes(accounts, sessions)
    }
}
