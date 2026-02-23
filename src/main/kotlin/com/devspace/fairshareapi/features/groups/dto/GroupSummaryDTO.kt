package com.devspace.fairshareapi.features.groups.dto

import com.devspace.fairshareapi.features.groups.domain.Group
import com.devspace.fairshareapi.features.groups.domain.GroupStatus
import java.math.BigDecimal
import java.time.Instant
import java.util.*

data class GroupSummaryDTO(
    val id: UUID,
    val name: String,
    val description: String?,
    val currency: String,
    val status: GroupStatus,
    val memberCount: Long,
    val yourBalance: BigDecimal?,
    val createdAt: Instant
) {
    constructor(group: Group, memberCount: Long, yourBalance: BigDecimal? = BigDecimal.ZERO): this(
        id = group.id!!,
        name = group.name,
        description = group.description,
        currency = group.currency,
        status = group.status,
        memberCount = memberCount,
        yourBalance = yourBalance,
        createdAt = group.createdAt!!
    )
}
