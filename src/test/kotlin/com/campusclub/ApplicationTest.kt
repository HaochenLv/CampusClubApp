package com.campusclub

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class ApplicationTest {
    @TempDir
    lateinit var tempDirectory: Path

    @Test
    fun `GET health returns OK with a JSON status`() = testApplication {
        // Exercise the real routes in memory without opening a network port.
        application {
            module(databasePath = tempDirectory.resolve("test.db"))
        }

        val response = client.get("/health")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(ContentType.Application.Json, response.contentType()?.withoutParameters())
        assertEquals("""{"status":"ok"}""", response.bodyAsText())
    }
}
