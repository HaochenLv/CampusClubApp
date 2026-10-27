package com.campusclub.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object PasswordHasher {
    private const val ITERATIONS = 600_000
    private const val KEY_BITS = 256
    private val random = SecureRandom()

    fun hash(password: String): String {
        val salt = ByteArray(16).also(random::nextBytes)
        val encoder = Base64.getEncoder()
        // Store the parameters with the hash so it can be verified after a restart.
        return listOf(
            "pbkdf2-sha256", ITERATIONS.toString(),
            encoder.encodeToString(salt), encoder.encodeToString(derive(password, salt)),
        ).joinToString(":")
    }

    fun verify(password: String, encodedHash: String): Boolean {
        val parts = encodedHash.split(':')
        if (parts.size != 4 || parts[0] != "pbkdf2-sha256" || parts[1] != ITERATIONS.toString()) {
            return false
        }
        return try {
            val salt = Base64.getDecoder().decode(parts[2])
            val expected = Base64.getDecoder().decode(parts[3])
            if (salt.size != 16 || expected.size != KEY_BITS / 8) return false
            MessageDigest.isEqual(expected, derive(password, salt))
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun derive(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
