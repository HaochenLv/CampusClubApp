package com.campusclub.data

import com.campusclub.clubs.*
import com.campusclub.http.ApiException
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable

@Serializable
data class AccountAccess(val id: Long, val campusNumber: String, val fullName: String, val status: String,
                         val roles: List<ClubMembership>, val accountType: String)
@Serializable
data class AccountStatusChange(val status: String, val expectedStatus: String, val campusNumber: String, val reason: String)
@Serializable
data class AdminActivity(val id: Long, val title: String, val club: String, val status: String, val versionId: Long, val revision: Int,
                         val clubId: Long)

internal fun checkedReason(value: String): String = value.trim().also {
    if (it.length !in 1..1000) throw ApiException(HttpStatusCode.BadRequest, "Give a reason (1–1000 characters).")
}

class AccountAdministration(private val database: Database) {
    fun directory(): List<AccountAccess> = database.read { db ->
        val roles = db.createStatement().use { s ->
            s.executeQuery("""SELECT r.user_id,r.club_id,c.name,r.role FROM club_roles r JOIN clubs c ON c.id=r.club_id
                ORDER BY c.name,r.role""").use { rows -> buildList {
                while (rows.next()) add(rows.getLong(1) to ClubMembership(rows.getLong(2),rows.getString(3),ClubRole.valueOf(rows.getString(4))))
            }.groupBy({ it.first }, { it.second }) }
        }
        db.createStatement().use { s ->
            s.executeQuery("""SELECT u.id,i.campus_number,i.full_name,u.status,i.account_type FROM app_users u
                JOIN university_identities i ON i.id=u.identity_id ORDER BY i.full_name,i.campus_number""").use { rows -> buildList {
                while (rows.next()) add(AccountAccess(rows.getLong(1),rows.getString(2),rows.getString(3),rows.getString(4),roles[rows.getLong(1)].orEmpty(), rows.getString(5)))
            } }
        }
    }

    fun activities(): List<AdminActivity> = database.read { db ->
        db.createStatement().use { s ->
            s.executeQuery("""SELECT a.id,COALESCE(published.title,v.title),c.name,
                CASE WHEN a.cancelled_at IS NOT NULL THEN 'CANCELLED'
                WHEN a.published_version_id IS NOT NULL AND a.published_version_id<>v.id THEN
                    'APPROVED / ' || CASE WHEN v.invalid_reason IS NOT NULL THEN 'INVALIDATED' ELSE v.review_status END
                WHEN v.invalid_reason IS NOT NULL THEN 'INVALIDATED' ELSE v.review_status END, v.id, v.revision, a.club_id
                FROM activities a JOIN clubs c ON c.id=a.club_id JOIN activity_versions v ON v.id=(
                SELECT id FROM activity_versions WHERE activity_id=a.id AND discarded_at IS NULL ORDER BY version_no DESC LIMIT 1)
                LEFT JOIN activity_versions published ON published.id=a.published_version_id
                WHERE a.removed_at IS NULL ORDER BY a.id DESC""").use { rows -> buildList {
                while (rows.next()) add(AdminActivity(rows.getLong(1), rows.getString(2), rows.getString(3), rows.getString(4),
                    rows.getLong(5), rows.getInt(6), rows.getLong("club_id")))
            } }
        }
    }

    fun changeStatus(adminId: Long, id: Long, change: AccountStatusChange) = database.transaction { db ->
        val reason = checkedReason(change.reason)
        val states = setOf("ACTIVE","SUSPENDED")
        if (change.status !in states || change.expectedStatus !in states || change.status == change.expectedStatus)
            throw ApiException(HttpStatusCode.BadRequest, "Choose a valid change of account status.")
        val account = db.prepareStatement("""SELECT u.status,i.campus_number FROM app_users u
            JOIN university_identities i ON i.id=u.identity_id WHERE u.id=?""").use { s ->
            s.setLong(1, id)
            s.executeQuery().use { rows ->
                if (!rows.next()) throw ApiException(HttpStatusCode.NotFound, "Account not found.")
                rows.getString(1) to rows.getString(2)
            }
        }
        if (account.first != change.expectedStatus || account.second != change.campusNumber)
            throw ApiException(HttpStatusCode.Conflict, "The account details changed. Refresh and confirm again.")
        db.prepareStatement("UPDATE app_users SET status=?,session_epoch=session_epoch+1 WHERE id=?").use { s ->
            s.setString(1, change.status); s.setLong(2, id); s.executeUpdate()
        }
        db.recordAudit(adminId, "ACCOUNT_STATUS_CHANGED", "user:$id", "before=${account.first}; after=${change.status}; reason=$reason")
    }
}
