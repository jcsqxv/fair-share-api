package com.devspace.fairshareapi.expenses.recurring.dto

import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.dto.ExpensePayerRequestDTO
import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseSplitRequestDTO
import com.devspace.fairshareapi.expenses.recurring.domain.Frequency
import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpense
import com.devspace.fairshareapi.expenses.recurring.domain.RecurringExpenseStatus
import com.devspace.fairshareapi.shared.openapi.MINOR_UNITS
import com.devspace.fairshareapi.shared.validation.NoControlCharacters
import com.devspace.fairshareapi.shared.validation.SingleLine
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * A recurring expense: the fields of an expense ([ExpenseRequest]) without its date, and a schedule.
 * [frequency] WEEKLY repeats on [startDate]'s weekday; MONTHLY on [dayOfMonth], 1 to 28. [startDate]
 * is today or later, and [endDate], if any, is the last day an expense can fall on.
 */
data class RecurringExpenseRequest(
    @field:SingleLine
    @field:NotBlank(message = "Title is required.")
    @field:Size(min = 1, max = 120, message = "Title must be between 1 and 120 characters.")
    val title: String,
    @field:Min(value = 1, message = "Amount must be greater than 0.")
    @field:Max(value = ExpenseRequest.MAX_AMOUNT, message = "Amount cannot exceed 1,000,000,000,000 minor units.")
    @field:Schema(description = MINOR_UNITS)
    val amount: Long,
    @field:Pattern(regexp = "^[A-Za-z]{3}$", message = "Currency must be a 3-letter code.")
    val currency: String? = null,
    @field:Valid
    val payers: List<ExpensePayerRequestDTO>? = null,
    val eachPaidOwnShare: Boolean = false,
    @field:NotNull(message = "Split type is required.")
    val splitType: SplitType,
    @field:SingleLine
    @field:Size(max = 50, message = "Category cannot exceed 50 characters.")
    val category: String? = null,
    @field:NoControlCharacters
    @field:Size(max = 1000, message = "Notes cannot exceed 1000 characters.")
    val notes: String? = null,
    @field:Valid
    @field:NotEmpty(message = "At least one participant is required.")
    val splits: List<ExpenseSplitRequestDTO>,
    @field:NotNull(message = "Frequency is required: WEEKLY or MONTHLY.")
    val frequency: Frequency?,
    @field:Min(value = 1, message = "Day of the month must be from 1 to 28.")
    @field:Max(value = 28, message = "Day of the month must be from 1 to 28.")
    val dayOfMonth: Int? = null,
    @field:NotNull(message = "Start date is required.")
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    /**
     * The version being edited, from the details. Not used when adding. Left out of the JSON when empty, so a
     * request without one keeps the fingerprint an Idempotency-Key was stored with.
     */
    @field:Schema(
        description =
            "Only for editing: the version the edit was made on. When it isn't the current one, the edit is refused " +
                "with `409 EDIT_CONFLICT`. Without it, the edit is saved whatever the current version is.",
    )
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val version: Long? = null,
) {
    /** The expense this template describes, on [date]. */
    fun toExpenseRequest(date: LocalDate) =
        ExpenseRequest(
            title = title,
            amount = amount,
            currency = currency,
            payers = payers,
            eachPaidOwnShare = eachPaidOwnShare,
            expenseDate = date,
            splitType = splitType,
            category = category,
            notes = notes,
            splits = splits,
        )
}

/** The expense [this] template describes, on [date]. */
fun RecurringExpense.toExpenseRequest(date: LocalDate) =
    ExpenseRequest(
        title = title,
        amount = amount,
        currency = currency,
        payers = if (eachPaidOwnShare) null else payers.map { ExpensePayerRequestDTO(it.userId, it.amount) },
        eachPaidOwnShare = eachPaidOwnShare,
        expenseDate = date,
        splitType = splitType,
        category = category,
        notes = notes,
        splits = splits.map { ExpenseSplitRequestDTO(it.userId, it.amount) },
    )

data class RecurringExpensePartDTO(
    val user: UserSummaryDTO,
    @field:Schema(description = MINOR_UNITS)
    val amount: Long?,
)

data class RecurringExpenseDTO(
    val id: UUID,
    val groupId: UUID,
    val createdBy: UserSummaryDTO,
    val title: String,
    /** In minor units of [currency]; converted into the group's currency when each expense is created. */
    @field:Schema(description = MINOR_UNITS)
    val amount: Long,
    val currency: String,
    val splitType: SplitType,
    val eachPaidOwnShare: Boolean,
    val payers: List<RecurringExpensePartDTO>,
    val splits: List<RecurringExpensePartDTO>,
    val category: String?,
    val notes: String?,
    val frequency: Frequency,
    val dayOfMonth: Int?,
    val startDate: LocalDate,
    val endDate: LocalDate?,
    val nextDueDate: LocalDate?,
    val status: RecurringExpenseStatus,
    /** Why the daily job paused it; empty when a person paused it. Names the people who left as they are now. */
    val pausedReason: String?,
    /** The people on it who had left the group when the job paused it, sorted by name. */
    val pausedMembers: List<UserSummaryDTO>,
    val createdAt: Instant,
    val updatedAt: Instant,
    @field:Schema(
        description =
            "Goes up each time it is edited, paused, resumed or ended, not when it adds an expense. Send it back when editing.",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val version: Long,
)

fun RecurringExpense.toDTO(users: Map<UUID, UserSummaryDTO>): RecurringExpenseDTO {
    val membersLeft = pausedMemberIds.orEmpty().mapNotNull { users[it] }.sortedBy { it.displayName }
    return RecurringExpenseDTO(
        id = id,
        groupId = groupId,
        createdBy = users.getValue(createdById),
        title = title,
        amount = amount,
        currency = currency,
        splitType = splitType,
        eachPaidOwnShare = eachPaidOwnShare,
        payers = payers.map { RecurringExpensePartDTO(users.getValue(it.userId), it.amount) },
        splits = splits.map { RecurringExpensePartDTO(users.getValue(it.userId), it.amount) },
        category = category,
        notes = notes,
        frequency = frequency,
        dayOfMonth = dayOfMonth,
        startDate = startDate,
        endDate = endDate,
        nextDueDate = nextDueDate,
        status = status,
        pausedReason = if (membersLeft.isEmpty()) pausedReason else membersLeftReason(membersLeft.map { it.displayName }),
        pausedMembers = membersLeft,
        createdAt = createdAt,
        updatedAt = updatedAt,
        version = version,
    )
}

/** Why a recurring expense paused when the people [names] had left the group. */
fun membersLeftReason(names: List<String>): String =
    if (names.size == 1) {
        "${names.single()} is not an active member of the group."
    } else {
        "${names.joinToString(", ")} are not active members of the group."
    }
