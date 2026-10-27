package com.campusclub.data

import com.campusclub.auth.AccountType
import com.campusclub.auth.PasswordHasher
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AccountRepositoryTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `startup is repeatable and preserves existing account data`() {
        val database = directory.resolve("accounts.db")
        val original = AccountRepository(database)
        val before = assertNotNull(original.findForLogin(AccountType.STUDENT, "S1001"))
        val replacementHash = PasswordHasher.hash("ChangedDemoPassword!")
        DriverManager.getConnection("jdbc:sqlite:$database").use { connection ->
            connection.prepareStatement(
                "UPDATE university_identities SET full_name = ?, password_hash = ? WHERE campus_number = ?",
            ).use { statement ->
                statement.setString(1, "Updated Demo Name")
                statement.setString(2, replacementHash)
                statement.setString(3, "S1001")
                statement.executeUpdate()
            }
            connection.createStatement().use { it.executeUpdate("UPDATE app_users SET status = 'SUSPENDED'") }
        }

        val reopened = AccountRepository(database)
        val after = assertNotNull(reopened.findForLogin(AccountType.STUDENT, "S1001"))
        assertEquals(before.profile.id, after.profile.id)
        assertEquals("Updated Demo Name", after.profile.fullName)
        assertEquals("SUSPENDED", after.profile.status)
        assertEquals(replacementHash, after.passwordHash)
        DriverManager.getConnection("jdbc:sqlite:$database").use { connection ->
            for (table in listOf("university_identities", "app_users")) {
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT COUNT(*) FROM $table").use { rows ->
                        rows.next()
                        assertEquals(3, rows.getInt(1))
                    }
                }
            }
        }
        // SQL-looking input is treated as a literal account number.
        assertNull(reopened.findForLogin(AccountType.STUDENT, "S1001' OR 1=1 --"))
    }
}
