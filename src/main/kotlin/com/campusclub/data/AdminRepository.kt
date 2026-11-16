package com.campusclub.data

import com.campusclub.admin.AdminProfile
import com.campusclub.admin.AuditEntry
import com.campusclub.admin.StoredAdmin

class AdminRepository(private val database: Database) {
    fun findForLogin(username: String): StoredAdmin? = database.read { connection ->
        connection.prepareStatement("SELECT * FROM admin_credentials WHERE username = ?").use {
            it.setString(1, username)
            it.executeQuery().use { rows ->
                if (rows.next()) StoredAdmin(AdminProfile(rows.getLong("id"), rows.getString("username")), rows.getString("password_hash")) else null
            }
        }
    }

    fun findById(id: Long): AdminProfile? = database.read { connection ->
        connection.prepareStatement("SELECT id, username FROM admin_credentials WHERE id = ?").use {
            it.setLong(1, id)
            it.executeQuery().use { rows -> if (rows.next()) AdminProfile(rows.getLong("id"), rows.getString("username")) else null }
        }
    }

    fun audit(adminId: Long, action: String) = database.transaction { it.recordAudit(adminId, action, "admin:$adminId") }

    fun auditLogs(): List<AuditEntry> = database.read { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT * FROM audit_logs ORDER BY id DESC LIMIT 100").use { rows ->
                buildList {
                    while (rows.next()) add(AuditEntry(rows.getLong("id"), rows.getLong("admin_id"), rows.getString("action"), rows.getString("target"), rows.getString("details"), rows.getString("occurred_at")))
                }
            }
        }
    }
}
