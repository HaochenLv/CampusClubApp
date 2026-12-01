package com.campusclub.clubs

import kotlinx.serialization.Serializable

@Serializable
enum class ClubRole { ORGANISER, REVIEWER }

@Serializable
enum class ClubStatus { ACTIVE, INACTIVE }

@Serializable
data class Club(val id: Long, val name: String, val description: String, val status: ClubStatus)

@Serializable
data class PublishAnnouncementRequest(val title: String, val body: String)

@Serializable
data class ClubAnnouncement(
    val id: Long, val clubId: Long, val clubName: String, val title: String, val body: String, val publishedAt: String,
)

@Serializable
data class CreateClubRequest(
    val name: String,
    val organiserId: Long,
    val reviewerId: Long,
    val description: String = "",
)

@Serializable
data class AssignRoleRequest(val userId: Long, val role: ClubRole, val reason: String)
@Serializable
data class ReasonRequest(val reason: String)

@Serializable
data class ChangeClubStatusRequest(val status: ClubStatus)

@Serializable
data class RoleAssignment(val clubId: Long, val userId: Long, val role: ClubRole)

@Serializable
data class ClubMembership(val clubId: Long, val clubName: String, val role: ClubRole)

@Serializable
data class ClubManagement(val club: Club, val roles: List<ClubRole>)

enum class FailureReason { INVALID_INPUT, NOT_FOUND, CONFLICT }

class ClubException(val reason: FailureReason, message: String) : RuntimeException(message)
