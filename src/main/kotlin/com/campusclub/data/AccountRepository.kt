package com.campusclub.data

import com.campusclub.auth.AccountType
import com.campusclub.auth.PasswordHasher
import com.campusclub.auth.StoredAccount
import com.campusclub.auth.UserProfile
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

class AccountRepository(databasePath: Path) {
    private val databaseUrl = "jdbc:sqlite:${databasePath.toAbsolutePath()}"

    init {
        Files.createDirectories(databasePath.toAbsolutePath().parent)
        openConnection().use { connection ->
            connection.autoCommit = false
            try {
                createTables(connection)
                seedDemoAccounts(connection)
                connection.commit()
            } catch (exception: Exception) {
                connection.rollback()
                throw exception
            }
        }
    }

    fun findForLogin(type: AccountType, campusNumber: String): StoredAccount? =
        openConnection().use { connection ->
            connection.prepareStatement(
                "$ACCOUNT_QUERY WHERE i.account_type = ? AND i.campus_number = ?",
            ).use { statement ->
                // Bound parameters keep request data separate from SQL syntax.
                statement.setString(1, type.name)
                statement.setString(2, campusNumber)
                statement.executeQuery().use { rows ->
                    if (rows.next()) StoredAccount(rows.profile(), rows.getString("password_hash")) else null
                }
            }
        }

    fun findUserById(id: Long): UserProfile? = openConnection().use { connection ->
        connection.prepareStatement("$ACCOUNT_QUERY WHERE u.id = ?").use { statement ->
            statement.setLong(1, id)
            statement.executeQuery().use { rows -> if (rows.next()) rows.profile() else null }
        }
    }

    private fun openConnection(): Connection {
        val connection = DriverManager.getConnection(databaseUrl)
        try {
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA foreign_keys = ON")
                statement.execute("PRAGMA busy_timeout = 5000")
            }
            return connection
        } catch (exception: Exception) {
            connection.close()
            throw exception
        }
    }

    private fun createTables(connection: Connection) {
        connection.createStatement().use { statement ->
            // School identity and Campus Club account remain separate, as in the design baseline.
            statement.executeUpdate(
                """
                CREATE TABLE IF NOT EXISTS university_identities (
                    id INTEGER PRIMARY KEY,
                    account_type TEXT NOT NULL CHECK (account_type IN ('STUDENT', 'TEACHER')),
                    campus_number TEXT NOT NULL,
                    full_name TEXT NOT NULL,
                    password_hash TEXT NOT NULL,
                    UNIQUE (account_type, campus_number)
                )
                """.trimIndent(),
            )
            statement.executeUpdate(
                """
                CREATE TABLE IF NOT EXISTS app_users (
                    id INTEGER PRIMARY KEY,
                    identity_id INTEGER NOT NULL UNIQUE REFERENCES university_identities(id),
                    status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED'))
                )
                """.trimIndent(),
            )
        }
    }

    private fun seedDemoAccounts(connection: Connection) {
        // These are public demonstration credentials, unrelated to real campus accounts.
        val demos = listOf(
            DemoAccount(AccountType.STUDENT, "S1001", "Alex Chen", "StudentDemo123!"),
            DemoAccount(AccountType.STUDENT, "S1002", "Jamie Lee", "StudentDemo456!"),
            DemoAccount(AccountType.TEACHER, "T2001", "Morgan Wu", "TeacherDemo123!"),
        )
        for (demo in demos) {
            val exists = connection.prepareStatement(
                "SELECT id FROM university_identities WHERE account_type = ? AND campus_number = ?",
            ).use { statement ->
                statement.setString(1, demo.type.name)
                statement.setString(2, demo.number)
                statement.executeQuery().use { it.next() }
            }
            // Startup fills missing demo identities without resetting existing passwords or status.
            if (!exists) {
                connection.prepareStatement(
                    """
                    INSERT INTO university_identities (account_type, campus_number, full_name, password_hash)
                    VALUES (?, ?, ?, ?)
                    """.trimIndent(),
                ).use { statement ->
                    statement.setString(1, demo.type.name)
                    statement.setString(2, demo.number)
                    statement.setString(3, demo.name)
                    statement.setString(4, PasswordHasher.hash(demo.password))
                    statement.executeUpdate()
                }
            }
            connection.prepareStatement(
                """
                INSERT INTO app_users (identity_id)
                SELECT id FROM university_identities WHERE account_type = ? AND campus_number = ?
                ON CONFLICT (identity_id) DO NOTHING
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, demo.type.name)
                statement.setString(2, demo.number)
                statement.executeUpdate()
            }
        }
    }

    private fun ResultSet.profile() = UserProfile(
        id = getLong("id"),
        accountType = AccountType.valueOf(getString("account_type")),
        campusNumber = getString("campus_number"),
        fullName = getString("full_name"),
        status = getString("status"),
    )

    private data class DemoAccount(val type: AccountType, val number: String, val name: String, val password: String)

    private companion object {
        const val ACCOUNT_QUERY = """
            SELECT u.id, i.account_type, i.campus_number, i.full_name, i.password_hash, u.status
            FROM app_users u JOIN university_identities i ON i.id = u.identity_id
        """
    }
}
