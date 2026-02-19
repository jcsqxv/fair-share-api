package com.devspace.fairshareapi.features.groups.repository

import com.devspace.fairshareapi.features.groups.domain.GroupMember
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface GroupMemberRepository : JpaRepository<GroupMember, UUID> {
}
