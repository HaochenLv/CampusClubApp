package com.campusclub.web

import io.ktor.http.ContentType
import io.ktor.server.http.content.staticResources
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.webRoutes(admin: Boolean) {
    val page = if (admin) "admin.html" else "index.html"
    val html = checkNotNull(object {}.javaClass.getResource("/web/$page")).readText()
    // Only explicit entry pages are served; API misses must remain 404s.
    get(if (admin) "/admin/" else "/") { call.respondText(html, ContentType.Text.Html) }
    if (!admin) {
        get("/activities/{id}") { call.respondText(html, ContentType.Text.Html) }
        val worker = checkNotNull(object {}.javaClass.getResource("/web/sw.js")).readText()
        get("/sw.js") { call.respondText(worker, ContentType.Application.JavaScript) }
    }
    if (admin) {
        get("/") { call.respondRedirect("/admin/") }
        get("/admin") { call.respondRedirect("/admin/") }
    }
    staticResources("/assets", "web/assets")
}
