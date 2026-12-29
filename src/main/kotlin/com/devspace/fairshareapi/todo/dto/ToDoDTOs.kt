package com.devspace.fairshareapi.todo.dto

import com.devspace.fairshareapi.shared.openapi.MINOR_UNITS
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

@Schema(
    description =
        "`SETTLEMENT_TO_CONFIRM`: `person` says they paid the caller, who confirms or disputes it. " +
            "`SETTLEMENT_DISPUTED`: `person` says the caller's payment didn't arrive, and the caller can still pay them. " +
            "`JOIN_REQUEST`: `person` asks to join a group the caller is an admin of.",
)
enum class ToDoType {
    SETTLEMENT_TO_CONFIRM,
    SETTLEMENT_DISPUTED,
    JOIN_REQUEST,
}

/** Something waiting for the caller in one of their groups. */
data class ToDoDTO(
    val type: ToDoType,
    val groupId: UUID,
    val groupName: String,
    val person: UserSummaryDTO,
    @field:Schema(description = "The payment, or null for a join request. $MINOR_UNITS")
    val amount: Long?,
    @field:Schema(description = "The group's currency, or null for a join request.")
    val currency: String?,
    @field:Schema(description = "The settlement's id, or the join request's.")
    val resourceId: UUID,
    @field:Schema(
        description = "When the payment was recorded, its latest proof was sent or it was disputed, or when the person asked to join.",
    )
    val happenedAt: Instant,
)
