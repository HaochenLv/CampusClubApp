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
import kotlin.test.assertTrue

class AccountRepositoryTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `legacy demo logins are renamed without recreating users or club roles`() {
        val path = directory.resolve("legacy.db")
        AccountRepository(path)
        val database = Database(path)
        database.transaction { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate("UPDATE university_identities SET campus_number='S1001', full_name='Preserved name' WHERE id=1")
                statement.executeUpdate("UPDATE university_identities SET campus_number='S1002' WHERE id=2")
                statement.executeUpdate("UPDATE university_identities SET campus_number='T2001' WHERE id=3")
                statement.executeUpdate("UPDATE app_users SET status='SUSPENDED' WHERE id=1")
                statement.executeUpdate("INSERT INTO clubs (id,name,description) VALUES (1,'Existing club','Keep this club')")
                statement.executeUpdate("INSERT INTO club_roles (club_id,user_id,role) VALUES (1,1,'ORGANISER')")
            }
            connection.prepareStatement("UPDATE university_identities SET password_hash=?").use {
                it.setString(1, PasswordHasher.hash("Previous password")); it.executeUpdate()
            }
        }
        val accounts = AccountRepository(path)
        for ((type, number, id) in listOf(Triple(AccountType.STUDENT,"s1",1L), Triple(AccountType.STUDENT,"s2",2L), Triple(AccountType.TEACHER,"t1",3L))) {
            val account = assertNotNull(accounts.findForLogin(type, number))
            assertEquals(id, account.profile.id)
            assertTrue(PasswordHasher.verify("123", account.passwordHash))
        }
        assertEquals("Preserved name", accounts.findUserById(1)!!.fullName)
        assertEquals("SUSPENDED", accounts.findUserById(1)!!.status)
        assertEquals(3, accounts.listUsers().size)
        assertEquals(1L, ClubRepository(database).listRoles(1).single().userId)
        assertEquals("Existing club", ClubRepository(database).listClubs().single().name)
        assertNull(accounts.findForLogin(AccountType.STUDENT,"S1001"))
    }

    @Test
    fun `startup is repeatable and preserves existing account data`() {
        val database = directory.resolve("accounts.db")
        val original = AccountRepository(database)
        val before = assertNotNull(original.findForLogin(AccountType.STUDENT, "s1"))
        val replacementHash = PasswordHasher.hash("ChangedDemoPassword!")
        DriverManager.getConnection("jdbc:sqlite:$database").use { connection ->
            connection.prepareStatement(
                "UPDATE university_identities SET full_name = ?, password_hash = ? WHERE campus_number = ?",
            ).use { statement ->
                statement.setString(1, "Updated Demo Name")
                statement.setString(2, replacementHash)
                statement.setString(3, "s1")
                statement.executeUpdate()
            }
            connection.createStatement().use { it.executeUpdate("UPDATE app_users SET status = 'SUSPENDED'") }
        }

        val reopened = AccountRepository(database)
        val after = assertNotNull(reopened.findForLogin(AccountType.STUDENT, "s1"))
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
        assertNull(reopened.findForLogin(AccountType.STUDENT, "s1' OR 1=1 --"))
    }
}
