package com.campusclub.data

import com.campusclub.clubs.*
import com.campusclub.http.ApiException
import io.ktor.http.HttpStatusCode
import java.sql.Connection
import java.sql.ResultSet

class ClubRepository(private val database: Database, private val clock: java.time.Clock = java.time.Clock.systemUTC()) {
    fun listClubs(activeOnly: Boolean = false): List<Club> = database.read { connection ->
        val filter = if (activeOnly) " WHERE status = 'ACTIVE'" else ""
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT * FROM clubs$filter ORDER BY id").use { rows ->
                buildList { while (rows.next()) add(rows.club()) }
            }
        }
    }

    fun findClub(id: Long): Club? = database.read { it.findClub(id) }

    fun announcements(activeOnly: Boolean = true): List<ClubAnnouncement> = database.read { db ->
        val clubFilter = if (activeOnly) "AND c.status='ACTIVE'" else ""
        db.createStatement().use { statement ->
            statement.executeQuery("""SELECT n.id,n.club_id,c.name,n.title,n.body,n.published_at
                FROM club_announcements n JOIN clubs c ON c.id=n.club_id
                WHERE n.deleted_at IS NULL $clubFilter ORDER BY n.id DESC""").use { rows -> buildList {
                    while (rows.next()) add(ClubAnnouncement(rows.getLong("id"), rows.getLong("club_id"),
                        rows.getString("name"), rows.getString("title"), rows.getString("body"), rows.getString("published_at")))
                } }
        }
    }

    fun publishAnnouncement(userId: Long, clubId: Long, request: PublishAnnouncementRequest): ClubAnnouncement {
        val title = request.title.trim()
        val body = request.body.trim()
        if (title.length !in 1..120 || body.length !in 1..5000) {
            throw ClubException(FailureReason.INVALID_INPUT, "Enter an announcement title (up to 120 characters) and a message (up to 5000).")
        }
        return database.transaction { db ->
            val club = db.requireAnnouncementOrganiser(userId, clubId)
            val publishedAt = clock.instant().toString()
            val id = db.prepareStatement("""INSERT INTO club_announcements(club_id,published_by,title,body,published_at)
                VALUES(?,?,?,?,?) RETURNING id""").use { statement ->
                statement.setLong(1, clubId)
                statement.setLong(2, userId)
                statement.setString(3, title)
                statement.setString(4, body)
                statement.setString(5, publishedAt)
                statement.executeQuery().use { rows ->
                    check(rows.next())
                    rows.getLong("id")
                }
            }
            ClubAnnouncement(id, club.id, club.name, title, body, publishedAt)
        }
    }

    fun deleteAnnouncement(userId: Long, clubId: Long, announcementId: Long) {
        database.transaction { db ->
            db.requireAnnouncementOrganiser(userId, clubId)
            db.markAnnouncementDeleted(announcementId, clubId)
        }
    }

    fun deleteAnnouncementAsAdmin(adminId: Long, announcementId: Long) {
        database.transaction { db ->
            val clubId = db.markAnnouncementDeleted(announcementId) ?: return@transaction
            db.recordAudit(adminId, "ANNOUNCEMENT_DELETED", "announcement:$announcementId", "club=$clubId")
        }
    }

    private fun Connection.requireAnnouncementOrganiser(userId: Long, clubId: Long): Club {
        val club = requireClub(clubId)
        val allowed = club.status == ClubStatus.ACTIVE && prepareStatement("""SELECT 1 FROM club_roles r
            JOIN app_users u ON u.id=r.user_id
            WHERE r.club_id=? AND r.user_id=? AND r.role='ORGANISER' AND u.status='ACTIVE'""").use { statement ->
            statement.setLong(1, clubId)
            statement.setLong(2, userId)
            statement.executeQuery().use { it.next() }
        }
        if (!allowed) throw ApiException(HttpStatusCode.Forbidden, "Only organisers of this active club can manage announcements.")
        return club
    }

    private fun Connection.markAnnouncementDeleted(announcementId: Long, clubId: Long? = null): Long? {
        val ownerClubId = prepareStatement("SELECT club_id FROM club_announcements WHERE id=?").use { statement ->
            statement.setLong(1, announcementId)
            statement.executeQuery().use { rows -> if (rows.next()) rows.getLong("club_id") else null }
        }
        if (ownerClubId == null || clubId != null && ownerClubId != clubId) {
            throw ApiException(HttpStatusCode.NotFound, "Announcement not found.")
        }
        return prepareStatement("UPDATE club_announcements SET deleted_at=? WHERE id=? AND deleted_at IS NULL").use { statement ->
            statement.setString(1, clock.instant().toString())
            statement.setLong(2, announcementId)
            if (statement.executeUpdate() == 1) ownerClubId else null
        }
    }

    fun create(adminId: Long, request: CreateClubRequest): Club = database.transaction { connection ->
        val name = request.name.trim()
        if (name.isEmpty() || name.length > 100 || request.description.length > 2000) {
            throw ClubException(FailureReason.INVALID_INPUT, "Club name must contain 1-100 characters; description must not exceed 2000.")
        }
        connection.validateAssignee(request.organiserId)
        connection.validateAssignee(request.reviewerId)
        connection.prepareStatement("SELECT id FROM clubs WHERE name = ?").use {
            it.setString(1, name)
            it.executeQuery().use { rows ->
                if (rows.next()) throw ClubException(FailureReason.CONFLICT, "Club name already exists.")
            }
        }
        connection.prepareStatement("INSERT INTO clubs (name, description) VALUES (?, ?)").use {
            it.setString(1, name)
            it.setString(2, request.description.trim())
            it.executeUpdate()
        }
        val id = connection.createStatement().use {
            it.executeQuery("SELECT last_insert_rowid()").use { rows -> rows.next(); rows.getLong(1) }
        }
        connection.insertRole(id, request.organiserId, ClubRole.ORGANISER)
        connection.insertRole(id, request.reviewerId, ClubRole.REVIEWER)
        connection.recordAudit(adminId, "CLUB_CREATED", "club:$id", "organiser=${request.organiserId};reviewer=${request.reviewerId}")
        checkNotNull(connection.findClub(id))
    }

    fun listRoles(clubId: Long): List<RoleAssignment> = database.read { connection ->
        connection.requireClub(clubId)
        connection.prepareStatement("SELECT * FROM club_roles WHERE club_id = ? ORDER BY user_id, role").use {
            it.setLong(1, clubId)
            it.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) add(RoleAssignment(clubId, rows.getLong("user_id"), ClubRole.valueOf(rows.getString("role"))))
                }
            }
        }
    }

    fun memberships(userId: Long): List<ClubMembership> = database.read { connection ->
        // Read current assignments on each request; revocation and deactivation take effect immediately.
        connection.prepareStatement(
            """SELECT c.id, c.name, r.role FROM club_roles r
                JOIN clubs c ON c.id = r.club_id JOIN app_users u ON u.id = r.user_id
                WHERE r.user_id = ? AND c.status = 'ACTIVE' AND u.status = 'ACTIVE'
                ORDER BY c.id, r.role""",
        ).use {
            it.setLong(1, userId)
            it.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) add(ClubMembership(rows.getLong("id"), rows.getString("name"), ClubRole.valueOf(rows.getString("role"))))
                }
            }
        }
    }

    fun grant(adminId: Long, clubId: Long, request: AssignRoleRequest): RoleAssignment = database.transaction { connection ->
        if (connection.requireClub(clubId).status != ClubStatus.ACTIVE) {
            throw ClubException(FailureReason.CONFLICT, "Club is inactive.")
        }
        connection.validateAssignee(request.userId)
        val reason = checkedReason(request.reason)
        val before = connection.roleNames(clubId, request.userId)
        val inserted = connection.insertRole(clubId, request.userId, request.role)
        if (!inserted) throw ClubException(FailureReason.CONFLICT, "Role is already assigned.")
        connection.recordAudit(adminId, "ROLE_GRANTED", "club:$clubId", "user=${request.userId}; before=$before; after=${connection.roleNames(clubId,request.userId)}; reason=$reason")
        RoleAssignment(clubId, request.userId, request.role)
    }

    fun revoke(adminId: Long, clubId: Long, userId: Long, role: ClubRole, reason: String) = database.transaction { connection ->
        connection.requireClub(clubId)
        val why = checkedReason(reason)
        val before = connection.roleNames(clubId, userId)
        connection.prepareStatement("DELETE FROM club_roles WHERE club_id = ? AND user_id = ? AND role = ?").use {
            it.setLong(1, clubId)
            it.setLong(2, userId)
            it.setString(3, role.name)
            if (it.executeUpdate() > 0) {
                connection.recordAudit(adminId, "ROLE_REVOKED", "club:$clubId", "user=$userId; before=$before; after=${connection.roleNames(clubId,userId)}; reason=$why")
            }
        }
    }

    fun changeStatus(adminId: Long, clubId: Long, status: ClubStatus): Club = database.transaction { connection ->
        val club = connection.requireClub(clubId)
        if (club.status != status) {
            connection.prepareStatement("UPDATE clubs SET status = ? WHERE id = ?").use {
                it.setString(1, status.name)
                it.setLong(2, clubId)
                it.executeUpdate()
            }
            if (status == ClubStatus.INACTIVE) connection.deactivateClubActivities(clubId, adminId, clock.instant(), database.mailRecipients)
            connection.recordAudit(adminId, "CLUB_STATUS_CHANGED", "club:$clubId", "${club.status}->$status")
        }
        club.copy(status = status)
    }

    private fun Connection.roleNames(clubId: Long, userId: Long): String =
        prepareStatement("SELECT role FROM club_roles WHERE club_id=? AND user_id=? ORDER BY role").use { s ->
            s.setLong(1, clubId); s.setLong(2, userId)
            s.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getString(1)) }.joinToString(",").ifEmpty { "none" } }
        }

    private fun Connection.validateAssignee(userId: Long) {
        // Club roles are independent of student or teacher identity.
        prepareStatement("SELECT status FROM app_users WHERE id = ?").use {
            it.setLong(1, userId)
            it.executeQuery().use { rows ->
                if (!rows.next()) throw ClubException(FailureReason.NOT_FOUND, "User not found.")
                if (rows.getString("status") != "ACTIVE") throw ClubException(FailureReason.CONFLICT, "User is suspended.")
            }
        }
    }

    private fun Connection.insertRole(clubId: Long, userId: Long, role: ClubRole): Boolean = prepareStatement(
        "INSERT INTO club_roles (club_id, user_id, role) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
    ).use {
        it.setLong(1, clubId)
        it.setLong(2, userId)
        it.setString(3, role.name)
        it.executeUpdate() == 1
    }

    private fun Connection.findClub(id: Long): Club? = prepareStatement("SELECT * FROM clubs WHERE id = ?").use {
        it.setLong(1, id)
        it.executeQuery().use { rows -> if (rows.next()) rows.club() else null }
    }

    private fun Connection.requireClub(id: Long): Club = findClub(id)
        ?: throw ClubException(FailureReason.NOT_FOUND, "Club not found.")

    private fun ResultSet.club() = Club(getLong("id"), getString("name"), getString("description"), ClubStatus.valueOf(getString("status")))
}
