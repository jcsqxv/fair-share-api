package com.devspace.fairshareapi.features.groups.service

import com.devspace.fairshareapi.features.groups.domain.Group
import com.devspace.fairshareapi.features.groups.domain.GroupMember
import com.devspace.fairshareapi.features.groups.domain.GroupMemberRole
import com.devspace.fairshareapi.features.groups.domain.GroupMemberStatus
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
}
