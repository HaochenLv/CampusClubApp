package com.campusclub.registrations

import com.campusclub.activities.PublishedActivity
import kotlinx.serialization.Serializable

@Serializable
enum class RegistrationStatus { NOT_OPEN, OPEN, FULL, CLOSED }

@Serializable
data class RegistrationAvailability(
    val activityId: Long,
    val registeredCount: Int,
    val remainingPlaces: Int,
    val status: RegistrationStatus,
    val registrationId: Long?,
    val canRegister: Boolean,
    val canWithdraw: Boolean,
)

@Serializable
data class UserRegistration(
    val id: Long,
    val activity: PublishedActivity,
    val registeredAt: String,
    val canWithdraw: Boolean,
    val status: String = "REGISTERED",
    val cancelReason: String? = null,
    val round: Int = 1,
    val remindAt: String? = null,
)

@Serializable
data class ReminderSetting(val remindAt: String?)

// A retry returns the existing registration instead of occupying another place.
data class RegistrationResult(val registration: UserRegistration, val created: Boolean)
