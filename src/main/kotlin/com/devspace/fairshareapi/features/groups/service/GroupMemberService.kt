package com.devspace.fairshareapi.features.groups.service

import com.devspace.fairshareapi.core.exception.GroupNotFoundException
import com.devspace.fairshareapi.core.exception.MemberAlreadyExistsException
import com.devspace.fairshareapi.core.exception.MemberNotFoundException
import com.devspace.fairshareapi.features.groups.domain.Group
import com.devspace.fairshareapi.features.groups.domain.GroupMember
import com.devspace.fairshareapi.features.groups.domain.GroupMemberRole
import com.devspace.fairshareapi.features.groups.domain.GroupMemberStatus
import com.devspace.fairshareapi.features.groups.dto.GroupInfo
import com.devspace.fairshareapi.features.groups.repository.GroupMemberRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.*

@Service
class GroupMemberService(
    private val groupMemberRepository: GroupMemberRepository
) {

    @Transactional
    fun createGroupMember(group: Group, userId: UUID, role: GroupMemberRole): GroupMember {
        return groupMemberRepository.save(
            GroupMember(
                group = group,
                userId = userId,
                role = role,
                status = GroupMemberStatus.ACTIVE,
                joinedAt = Instant.now()
            )
        )
    }

    @Transactional(readOnly = true)
    fun getGroupInfoByUserId(userId: UUID): List<GroupInfo> {
        val status = GroupMemberStatus.ACTIVE
        return groupMemberRepository.getGroupInfoByUserIdAndStatus(userId, status)
    }

    @Transactional(readOnly = true)
    fun findGroupMembers(groupId: UUID, userId: UUID): List<GroupMember>? {
        val status = GroupMemberStatus.ACTIVE
        val groupMembers = groupMemberRepository.findAllByGroup_IdAndStatus(groupId, status)
        if (groupMembers.isEmpty()) {
            throw GroupNotFoundException()
        }
        if (groupMembers.none { it.userId == userId }) {
            return null
        }
        return groupMembers
    }

    @Transactional(readOnly = true)
    fun findGroupMemberRole(groupId: UUID, userId: UUID): GroupMemberRole {
        return groupMemberRepository.findGroupMemberRole(groupId, userId)
            ?: throw MemberNotFoundException()
    }

    @Transactional(readOnly = true)
    fun findGroupMember(groupId: UUID, userId: UUID): GroupMember {
        return groupMemberRepository.findGroupMember(groupId, userId)
            ?: throw MemberNotFoundException()
    }

    @Transactional(readOnly = true)
    fun checkNotAlreadyMember(groupId: UUID, inviteeEmail: String) {
        val normalizedEmail = inviteeEmail.trim().lowercase()
        if (groupMemberRepository.existsActiveMembership(groupId, normalizedEmail)) {
            throw MemberAlreadyExistsException()
        }
    }

    @Transactional(readOnly = true)
    fun checkNotAlreadyMember(groupId: UUID, userId: UUID) {
        if (groupMemberRepository.existsActiveMembership(groupId, userId)) {
            throw MemberAlreadyExistsException()
        }
    }
}
