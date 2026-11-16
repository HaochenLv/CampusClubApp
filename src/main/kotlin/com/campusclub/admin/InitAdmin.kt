package com.campusclub.admin

import com.campusclub.auth.PasswordHasher
import com.campusclub.data.Database
import com.campusclub.data.recordAudit
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

fun main() {
    val file = initializeAdmin(Database.defaultPath())
    println(if (file == null) "Administrator already exists; credentials were not changed."
        else "Administrator created. Read the initial credentials locally at: $file")
}

fun initializeAdmin(path: Path): Path? {
    val database = Database(path)
    val file = path.toAbsolutePath().parent.resolve("admin-initial-password.txt")
    var createdFile = false
    try {
        return database.transaction { connection ->
            val exists = connection.createStatement().use {
                it.executeQuery("SELECT id FROM admin_credentials").use { rows -> rows.next() }
            }
            if (exists) return@transaction null
            // The local course demo uses the same short password as its student and teacher accounts.
            val password = "123"
            // Create exclusively with owner-only permissions; never overwrite an existing credentials file.
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            createdFile = true
            Files.writeString(file, "username=admin\npassword=$password\n")
            connection.prepareStatement("INSERT INTO admin_credentials (id, username, password_hash) VALUES (1, 'admin', ?)").use {
                it.setString(1, PasswordHasher.hash(password))
                it.executeUpdate()
            }
            connection.recordAudit(1, "ADMIN_INITIALIZED", "admin:1")
            file
        }
    } catch (exception: Exception) {
        if (createdFile) Files.deleteIfExists(file)
        throw exception
    }
}
