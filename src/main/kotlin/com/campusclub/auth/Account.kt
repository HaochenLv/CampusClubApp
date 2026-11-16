package com.campusclub.auth

import kotlinx.serialization.Serializable

// Identity types do not grant club roles; those will be managed separately.
@Serializable
enum class AccountType { STUDENT, TEACHER }

@Serializable
data class LoginRequest(
    val accountType: AccountType,
    val campusNumber: String,
    val password: String,
)

@Serializable
data class UserProfile(
    val id: Long,
    val accountType: AccountType,
    val campusNumber: String,
    val fullName: String,
    val status: String,
    @kotlinx.serialization.Transient val sessionEpoch: Long = 0,
)

@Serializable
data class ErrorResponse(val error: String)

// Database credentials are kept separate from the profile returned by the API.
data class StoredAccount(val profile: UserProfile, val passwordHash: String)
