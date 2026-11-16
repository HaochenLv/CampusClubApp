package com.campusclub.data

import com.campusclub.auth.AccountType
import com.campusclub.auth.PasswordHasher
import com.campusclub.auth.StoredAccount
import com.campusclub.auth.UserProfile
import java.nio.file.Path
import java.sql.Connection
import java.sql.ResultSet

class AccountRepository(databasePath: Path) {
    private val database = Database(databasePath)

    init {
        database.transaction { seedDemoAccounts(it) }
    }

    fun findForLogin(type: AccountType, campusNumber: String): StoredAccount? =
        openConnection().use { connection ->
            connection.prepareStatement(
                "$ACCOUNT_QUERY WHERE i.account_type = ? AND i.campus_number = ?",
            ).use { statement ->
                // Bound parameters keep request data separate from SQL syntax.
                statement.setString(1, type.name)
                statement.setString(2, campusNumber.trim().lowercase())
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

    fun listUsers(): List<UserProfile> = database.read { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("$ACCOUNT_QUERY ORDER BY u.id").use { rows ->
                buildList { while (rows.next()) add(rows.profile()) }
            }
        }
    }

    private fun openConnection(): Connection = database.openConnection()

    private fun seedDemoAccounts(connection: Connection) {
        // These are public demonstration credentials, unrelated to real campus accounts.
        val demos = listOf(
            DemoAccount(AccountType.STUDENT, "s1", "S1001", "Alex Chen", "123"),
            DemoAccount(AccountType.STUDENT, "s2", "S1002", "Jamie Lee", "123"),
            DemoAccount(AccountType.TEACHER, "t1", "T2001", "Morgan Wu", "123"),
        )
        for (demo in demos) {
            val exists = connection.prepareStatement(
                "SELECT id FROM university_identities WHERE account_type = ? AND campus_number = ?",
            ).use { statement ->
                statement.setString(1, demo.type.name)
                statement.setString(2, demo.number)
                statement.executeQuery().use { it.next() }
            }
            // Existing short logins keep their passwords and status on subsequent starts.
            if (!exists) {
                val initialHash = PasswordHasher.hash(demo.password)
                // Rename legacy demo logins in place so club roles and activity authors keep their IDs.
                connection.prepareStatement(
                    "UPDATE university_identities SET campus_number = ?, password_hash = ? WHERE account_type = ? AND campus_number = ?",
                ).use { statement ->
                    statement.setString(1, demo.number)
                    statement.setString(2, initialHash)
                    statement.setString(3, demo.type.name)
                    statement.setString(4, demo.legacyNumber)
                    statement.executeUpdate()
                }
                connection.prepareStatement(
                    """
                    INSERT INTO university_identities (account_type, campus_number, full_name, password_hash)
                    VALUES (?, ?, ?, ?)
                    ON CONFLICT (account_type, campus_number) DO NOTHING
                    """.trimIndent(),
                ).use { statement ->
                    statement.setString(1, demo.type.name)
                    statement.setString(2, demo.number)
                    statement.setString(3, demo.name)
                    statement.setString(4, initialHash)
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
        status = getString("status"), sessionEpoch = getLong("session_epoch"),
    )

    private data class DemoAccount(val type: AccountType, val number: String, val legacyNumber: String, val name: String, val password: String)

    private companion object {
        const val ACCOUNT_QUERY = """
            SELECT u.id, i.account_type, i.campus_number, i.full_name, i.password_hash, u.status, u.session_epoch
            FROM app_users u JOIN university_identities i ON i.id = u.identity_id
        """
    }
}
