package com.campusclub.data

import java.sql.Connection

/** Runs under the same write transaction as the original M0–M4 schema initializer. */
internal fun upgradeCampusSchema(db: Connection) {
    fun hasColumn(table: String, name: String): Boolean = db.createStatement().use { s ->
        s.executeQuery("PRAGMA table_info($table)").use { rows ->
            while (rows.next()) if (rows.getString("name") == name) return true
            false
        }
    }
    db.createStatement().use { s ->
        if (!hasColumn("activities", "cancel_reason")) {
            s.executeUpdate("ALTER TABLE activities ADD COLUMN cancel_reason TEXT")
            s.executeUpdate("ALTER TABLE activities ADD COLUMN cancelled_at TEXT")
            s.executeUpdate("ALTER TABLE activities ADD COLUMN cancelled_by TEXT")
        }
        if (!hasColumn("activity_versions", "invalid_reason")) {
            s.executeUpdate("ALTER TABLE activity_versions ADD COLUMN invalid_reason TEXT")
        }
        if (!hasColumn("activities", "removed_at")) {
            s.executeUpdate("ALTER TABLE activities ADD COLUMN removed_at TEXT")
        }
        if (!hasColumn("activity_versions", "discarded_at")) {
            s.executeUpdate("ALTER TABLE activity_versions ADD COLUMN discarded_at TEXT")
            s.executeUpdate("DROP INDEX IF EXISTS one_working_activity_version")
            s.executeUpdate("""CREATE UNIQUE INDEX one_working_activity_version ON activity_versions(activity_id)
                WHERE review_status IN ('DRAFT','PENDING_REVIEW') AND invalid_reason IS NULL AND discarded_at IS NULL""")
        }
        if (!hasColumn("app_users", "session_epoch")) {
            s.executeUpdate("ALTER TABLE app_users ADD COLUMN session_epoch INTEGER NOT NULL DEFAULT 0")
        }
        s.executeUpdate("""CREATE TABLE IF NOT EXISTS registration_rounds (
            activity_id INTEGER NOT NULL REFERENCES activities(id),
            round_no INTEGER NOT NULL CHECK(round_no > 0),
            initial_version_id INTEGER NOT NULL REFERENCES activity_versions(id),
            ended_at TEXT, final_version_id INTEGER REFERENCES activity_versions(id),
            PRIMARY KEY(activity_id, round_no))""")
        s.executeUpdate("""CREATE UNIQUE INDEX IF NOT EXISTS current_round ON registration_rounds(activity_id)
            WHERE ended_at IS NULL""")
        if (!hasColumn("registrations", "round_no")) {
            // Every published M4 activity had precisely one round, including those without bookings.
            s.executeUpdate("""INSERT OR IGNORE INTO registration_rounds(activity_id,round_no,initial_version_id)
                SELECT id,1,published_version_id FROM activities WHERE published_version_id IS NOT NULL""")
            s.executeUpdate("ALTER TABLE registrations RENAME TO m4_registrations")
            s.executeUpdate("""CREATE TABLE registrations (
                id INTEGER PRIMARY KEY, activity_id INTEGER NOT NULL REFERENCES activities(id),
                round_no INTEGER NOT NULL, student_id INTEGER NOT NULL REFERENCES app_users(id),
                status TEXT NOT NULL CHECK(status IN ('REGISTERED','WITHDRAWN','SUPERSEDED','CANCELLED')),
                registered_at TEXT NOT NULL, withdrawn_at TEXT,
                CHECK ((status='WITHDRAWN') = (withdrawn_at IS NOT NULL)),
                FOREIGN KEY(activity_id,round_no) REFERENCES registration_rounds(activity_id,round_no))""")
            s.executeUpdate("""INSERT INTO registrations(id,activity_id,round_no,student_id,status,registered_at,withdrawn_at)
                SELECT id,activity_id,1,student_id,status,registered_at,withdrawn_at FROM m4_registrations""")
            s.executeUpdate("DROP TABLE m4_registrations")
            s.executeUpdate("""CREATE UNIQUE INDEX one_active_registration ON registrations(activity_id,student_id)
                WHERE status='REGISTERED'""")
            s.executeUpdate("CREATE INDEX student_registrations ON registrations(student_id,status)")
        }
        s.executeUpdate("""CREATE TABLE IF NOT EXISTS notifications (
            id INTEGER PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES app_users(id),
            activity_id INTEGER NOT NULL REFERENCES activities(id), kind TEXT NOT NULL,
            message TEXT NOT NULL, created_at TEXT NOT NULL, acknowledged_at TEXT)""")
        if (!hasColumn("notifications", "activity_starts_at")) {
            s.executeUpdate("ALTER TABLE notifications ADD COLUMN activity_starts_at TEXT")
        }
        s.executeUpdate("CREATE INDEX IF NOT EXISTS user_notifications ON notifications(user_id,acknowledged_at,id)")
        s.executeUpdate("""CREATE TABLE IF NOT EXISTS email_outbox (
            notification_id INTEGER PRIMARY KEY REFERENCES notifications(id), recipient TEXT NOT NULL,
            attempts INTEGER NOT NULL DEFAULT 0, next_attempt INTEGER NOT NULL DEFAULT 0,
            sent_at TEXT, last_error TEXT)""")
        s.executeUpdate("""CREATE TABLE IF NOT EXISTS club_announcements (
            id INTEGER PRIMARY KEY, club_id INTEGER NOT NULL REFERENCES clubs(id),
            published_by INTEGER NOT NULL REFERENCES app_users(id), title TEXT NOT NULL,
            body TEXT NOT NULL, published_at TEXT NOT NULL, deleted_at TEXT)""")
        if (!hasColumn("club_announcements", "deleted_at")) {
            s.executeUpdate("ALTER TABLE club_announcements ADD COLUMN deleted_at TEXT")
        }
        s.executeUpdate("""CREATE TABLE IF NOT EXISTS activity_reminders (
            registration_id INTEGER PRIMARY KEY REFERENCES registrations(id) ON DELETE CASCADE,
            remind_at INTEGER NOT NULL)""")
        s.executeUpdate("CREATE INDEX IF NOT EXISTS due_activity_reminders ON activity_reminders(remind_at)")
        s.executeUpdate("""CREATE TRIGGER IF NOT EXISTS clear_inactive_booking_reminder
            AFTER UPDATE OF status ON registrations
            WHEN OLD.status='REGISTERED' AND NEW.status<>'REGISTERED'
            BEGIN
                DELETE FROM activity_reminders WHERE registration_id=NEW.id;
            END""")
    }
}
