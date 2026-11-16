package com.campusclub.data

import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.time.Instant

class Database(
    path: Path,
    val mailRecipients: Map<String, String> = configuredMailRecipients(System.getenv("CAMPUS_CLUB_MAIL_TO")),
) {
    private val url = "jdbc:sqlite:${path.toAbsolutePath()}"

    init {
        Files.createDirectories(path.toAbsolutePath().parent)
        transaction { connection ->
            connection.createStatement().use { statement ->
                // Additive initialization preserves accounts and password hashes from M1.
                for (sql in SCHEMA) statement.executeUpdate(sql)
                upgradeCampusSchema(connection)
            }
        }
    }

    fun openConnection(): Connection {
        val connection = DriverManager.getConnection(url)
        try {
            connection.createStatement().use {
                it.execute("PRAGMA foreign_keys = ON")
                it.execute("PRAGMA busy_timeout = 5000")
            }
            return connection
        } catch (exception: Exception) {
            connection.close()
            throw exception
        }
    }

    fun <T> read(block: (Connection) -> T): T = openConnection().use { connection ->
        // Permissions, versions and counts read together must come from the same snapshot.
        connection.autoCommit = false
        try {
            block(connection).also { connection.commit() }
        } catch (error: Exception) {
            connection.rollback()
            throw error
        }
    }

    fun <T> transaction(block: (Connection) -> T): T = openConnection().use { connection ->
        // Reserve the writer before checking and changing related records.
        connection.createStatement().use { it.execute("BEGIN IMMEDIATE") }
        try {
            val result = block(connection)
            connection.createStatement().use { it.execute("COMMIT") }
            result
        } catch (exception: Exception) {
            connection.createStatement().use { it.execute("ROLLBACK") }
            throw exception
        }
    }

    companion object {
        fun defaultPath(): Path = Path.of(System.getenv("CAMPUS_CLUB_DB") ?: "data/campus_club.db")

        private val SCHEMA = listOf(
            """CREATE TABLE IF NOT EXISTS university_identities (
                id INTEGER PRIMARY KEY,
                account_type TEXT NOT NULL CHECK (account_type IN ('STUDENT', 'TEACHER')),
                campus_number TEXT NOT NULL,
                full_name TEXT NOT NULL,
                password_hash TEXT NOT NULL,
                UNIQUE (account_type, campus_number)
            )""",
            """CREATE TABLE IF NOT EXISTS app_users (
                id INTEGER PRIMARY KEY,
                identity_id INTEGER NOT NULL UNIQUE REFERENCES university_identities(id),
                status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED'))
            )""",
            """CREATE TABLE IF NOT EXISTS admin_credentials (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                username TEXT NOT NULL UNIQUE,
                password_hash TEXT NOT NULL
            )""",
            """CREATE TABLE IF NOT EXISTS clubs (
                id INTEGER PRIMARY KEY,
                name TEXT NOT NULL COLLATE NOCASE UNIQUE,
                description TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE'))
            )""",
            """CREATE TABLE IF NOT EXISTS club_roles (
                club_id INTEGER NOT NULL REFERENCES clubs(id),
                user_id INTEGER NOT NULL REFERENCES app_users(id),
                role TEXT NOT NULL CHECK (role IN ('ORGANISER', 'REVIEWER')),
                PRIMARY KEY (club_id, user_id, role)
            )""",
            """CREATE TABLE IF NOT EXISTS activities (
                id INTEGER PRIMARY KEY,
                club_id INTEGER NOT NULL REFERENCES clubs(id),
                created_by INTEGER NOT NULL REFERENCES app_users(id),
                published_version_id INTEGER REFERENCES activity_versions(id)
            )""",
            """CREATE TABLE IF NOT EXISTS activity_versions (
                id INTEGER PRIMARY KEY,
                activity_id INTEGER NOT NULL REFERENCES activities(id),
                version_no INTEGER NOT NULL CHECK (version_no > 0),
                revision INTEGER NOT NULL DEFAULT 1 CHECK (revision > 0),
                review_status TEXT NOT NULL CHECK (review_status IN ('DRAFT', 'PENDING_REVIEW', 'CHANGES_REQUESTED', 'REJECTED', 'APPROVED')),
                title TEXT NOT NULL,
                description TEXT NOT NULL,
                location TEXT NOT NULL,
                requirements TEXT NOT NULL,
                capacity INTEGER NOT NULL CHECK (capacity BETWEEN 1 AND 10000),
                registration_opens_at TEXT NOT NULL,
                registration_closes_at TEXT NOT NULL,
                starts_at TEXT NOT NULL,
                ends_at TEXT NOT NULL,
                created_by INTEGER NOT NULL REFERENCES app_users(id),
                created_at TEXT NOT NULL,
                submitted_at TEXT,
                UNIQUE (activity_id, version_no)
            )""",
            """CREATE UNIQUE INDEX IF NOT EXISTS one_working_activity_version
                ON activity_versions(activity_id) WHERE review_status IN ('DRAFT', 'PENDING_REVIEW')""",
            """CREATE TABLE IF NOT EXISTS review_decisions (
                id INTEGER PRIMARY KEY,
                version_id INTEGER NOT NULL UNIQUE REFERENCES activity_versions(id),
                reviewer_id INTEGER NOT NULL REFERENCES app_users(id),
                decision TEXT NOT NULL CHECK (decision IN ('APPROVE', 'REQUEST_CHANGES', 'REJECT')),
                comment TEXT NOT NULL,
                reviewed_at TEXT NOT NULL
            )""",
            """CREATE TABLE IF NOT EXISTS registrations (
                id INTEGER PRIMARY KEY,
                activity_id INTEGER NOT NULL REFERENCES activities(id),
                student_id INTEGER NOT NULL REFERENCES app_users(id),
                status TEXT NOT NULL CHECK (status IN ('REGISTERED', 'WITHDRAWN')),
                registered_at TEXT NOT NULL,
                withdrawn_at TEXT,
                CHECK ((status='REGISTERED' AND withdrawn_at IS NULL) OR (status='WITHDRAWN' AND withdrawn_at IS NOT NULL))
            )""",
            """CREATE UNIQUE INDEX IF NOT EXISTS one_active_registration
                ON registrations(activity_id, student_id) WHERE status='REGISTERED'""",
            """CREATE INDEX IF NOT EXISTS student_registrations
                ON registrations(student_id, status)""",
            """CREATE TABLE IF NOT EXISTS audit_logs (
                id INTEGER PRIMARY KEY,
                admin_id INTEGER NOT NULL REFERENCES admin_credentials(id),
                action TEXT NOT NULL,
                target TEXT NOT NULL,
                details TEXT NOT NULL,
                occurred_at TEXT NOT NULL
            )""",
        )
    }
}

// Call inside the same transaction as the action, so a change and its audit record commit together.
fun Connection.recordAudit(adminId: Long, action: String, target: String, details: String = "") {
    prepareStatement(
        "INSERT INTO audit_logs (admin_id, action, target, details, occurred_at) VALUES (?, ?, ?, ?, ?)",
    ).use {
        it.setLong(1, adminId)
        it.setString(2, action)
        it.setString(3, target)
        it.setString(4, details)
        it.setString(5, Instant.now().toString())
        it.executeUpdate()
    }
}
