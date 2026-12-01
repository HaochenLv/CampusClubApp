package com.campusclub

import com.campusclub.activities.activityRoutes
import com.campusclub.admin.adminRoutes
import com.campusclub.auth.SessionStore
import com.campusclub.auth.authRoutes
import com.campusclub.clubs.clubRoutes
import com.campusclub.data.*
import com.campusclub.http.configureHttp
import com.campusclub.registrations.registrationRoutes
import com.campusclub.web.webRoutes
import com.campusclub.notifications.notificationRoutes
import com.campusclub.notifications.startMailDelivery
import com.campusclub.notifications.startReminderDelivery
import io.ktor.http.ContentType
import io.ktor.server.application.Application
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import java.nio.file.Path
import java.time.Clock

fun main() {
    // Distinct applications keep admin routes out of the ordinary listener entirely.
    val userHost = System.getenv("CAMPUS_CLUB_HOST").orEmpty().trim().ifBlank { "127.0.0.1" }
    val users = embeddedServer(Netty, host = userHost, port = 8080) { module() }
    val admin = embeddedServer(Netty, host = "127.0.0.1", port = 8081) { adminModule() }
    try {
        users.start(wait = false)
        admin.start(wait = true)
    } finally {
        admin.stop(500, 2000)
        users.stop(500, 2000)
    }
}

fun Application.module(databasePath: Path = Database.defaultPath(), sessions: SessionStore = SessionStore(), clock: Clock = Clock.systemUTC()) {
    val accounts = AccountRepository(databasePath)
    val database = Database(databasePath)
    startMailDelivery(database, clock)
    val clubs = ClubRepository(database, clock)
    val activities = ActivityRepository(database, clock)
    val registrations = RegistrationRepository(database, clock)
    val reminders = ReminderRepository(database, clock)
    startReminderDelivery(reminders)
    configureHttp()
    routing {
        get("/health") { call.respondText("""{"status":"ok"}""", ContentType.Application.Json) }
        authRoutes(accounts, sessions)
        clubRoutes(accounts, clubs, sessions)
        activityRoutes(accounts, activities, sessions)
        registrationRoutes(accounts, registrations, reminders, sessions)
        notificationRoutes(accounts, NotificationRepository(database, clock), sessions)
        webRoutes(admin = false)
    }
}

fun Application.adminModule(databasePath: Path = Database.defaultPath(), sessions: SessionStore = SessionStore()) {
    val database = Database(databasePath)
    val accounts = AccountRepository(databasePath)
    configureHttp()
    routing {
        adminRoutes(AdminRepository(database), accounts, ClubRepository(database), sessions, AccountAdministration(database), ActivityRepository(database))
        webRoutes(admin = true)
    }
}
