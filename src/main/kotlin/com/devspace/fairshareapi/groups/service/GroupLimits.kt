package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.shared.exception.ApprovalGroupFullException
import com.devspace.fairshareapi.shared.exception.GroupFullException
import com.devspace.fairshareapi.shared.exception.GroupLimitReachedException
import com.devspace.fairshareapi.shared.exception.MemberGroupLimitReachedException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * How many active members a group can have, and how many groups a person can be in; 0 means no limit. Archived
 * groups don't count for a person. Whoever is already above a limit keeps everything; only one more is refused.
 *
 * A check only holds while the rows it counted can't grow, so the caller first locks the person's account and then
 * the group, always in that order. Holding them the other way round could make two requests wait for each other.
 */
@Component
class GroupLimits(
    private val groupMemberRepository: GroupMemberRepository,
    @Value($$"${app.limits.members-per-group:30}") private val membersPerGroup: Int,
    @Value($$"${app.limits.groups-per-person:50}") private val groupsPerPerson: Int,
) {
    init {
        require(membersPerGroup >= 0 && groupsPerPerson >= 0) { "A limit for groups can't be negative." }
    }

    /** The most people in a group, or null without a limit. */
    val memberLimit: Int? get() = membersPerGroup.takeIf { it > 0 }

    /** The most groups a person can be in, or null without a limit. */
    val groupLimit: Int? get() = groupsPerPerson.takeIf { it > 0 }

    fun isFull(groupId: UUID): Boolean =
        membersPerGroup > 0 && groupMemberRepository.countByGroupIdAndStatus(groupId, MemberStatus.ACTIVE) >= membersPerGroup

    /** Before the caller joins the group, or asks to. */
    fun requireMayJoin(
        groupId: UUID,
        userId: UUID,
    ) {
        if (isFull(groupId)) throw GroupFullException(membersPerGroup)
        requireAnotherGroup(userId)
    }

    /** Before the caller gets one more group. */
    fun requireAnotherGroup(userId: UUID) {
        if (!isAtGroupLimit(userId)) return
        val canArchive = groupMemberRepository.isAdminOfAnyGroup(userId, MemberRole.ADMIN, MemberStatus.ACTIVE, GroupStatus.ACTIVE)
        throw GroupLimitReachedException(groupsPerPerson, canArchive)
    }

    /** Before an admin lets [name] in. Says nothing about why the person can't join another group. */
    fun requireMayApprove(
        groupId: UUID,
        userId: UUID,
        name: String,
    ) {
        if (isFull(groupId)) throw ApprovalGroupFullException(name)
        if (isAtGroupLimit(userId)) throw MemberGroupLimitReachedException(name)
    }

    private fun isAtGroupLimit(userId: UUID): Boolean =
        groupsPerPerson > 0 &&
            groupMemberRepository.countGroups(userId, MemberStatus.ACTIVE, GroupStatus.ACTIVE) >= groupsPerPerson
}
