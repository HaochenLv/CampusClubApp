package com.campusclub.admin

import kotlinx.serialization.Serializable

@Serializable
data class AdminLoginRequest(val username: String, val password: String)

@Serializable
data class AdminProfile(val id: Long, val username: String)

data class StoredAdmin(val profile: AdminProfile, val passwordHash: String)

@Serializable
data class AuditEntry(val id: Long, val adminId: Long, val action: String, val target: String, val details: String, val occurredAt: String)
