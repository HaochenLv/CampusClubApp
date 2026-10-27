package com.campusclub

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing

fun main() {
    // Bind to the loopback address so the server is accessible only on this Mac.
    embeddedServer(
        factory = Netty,
        host = "127.0.0.1",
        port = 8080,
        module = Application::module,
    ).start(wait = true)
}

// Both the real server and the test application use the same route configuration.
fun Application.module() {
    routing {
        get("/health") {
            // This fixed response only confirms that the server can handle requests.
            call.respondText(
                text = """{"status":"ok"}""",
                contentType = ContentType.Application.Json,
                status = HttpStatusCode.OK,
            )
        }
    }
}
