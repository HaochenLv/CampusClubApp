package com.campusclub.auth

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PasswordHasherTest {
    @Test
    fun `equal passwords receive different salts and still verify`() {
        val password = "DemoPassword123!"
        val first = PasswordHasher.hash(password)
        val second = PasswordHasher.hash(password)
        assertNotEquals(first, second)
        assertFalse(first.contains(password))
        assertTrue(PasswordHasher.verify(password, first))
        assertTrue(PasswordHasher.verify(password, second))
        assertFalse(PasswordHasher.verify("wrong", first))
    }

    @Test
    fun `malformed stored hashes cannot authenticate`() {
        assertFalse(PasswordHasher.verify("password", "password"))
        assertFalse(PasswordHasher.verify("password", "pbkdf2-sha256:600000:!:!"))
    }
}
