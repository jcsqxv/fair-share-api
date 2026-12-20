package com.devspace.fairshareapi.expenses.dto

import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.domain.SplitType
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.format.annotation.DateTimeFormat
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class ExpenseFilterRequest(
    val category: String? = null,
    val payerId: UUID? = null,
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val fromDate: LocalDate? = null,
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val toDate: LocalDate? = null,
    val includeDeleted: Boolean = false,
)

data class CreateExpenseRequest(
    @field:NotBlank(message = "Title is required.")
    @field:Size(min = 1, max = 120, message = "Title must be between 1 and 120 characters.")
    val title: String,
    @field:Min(value = 1, message = "Amount must be greater than 0.")
    val amount: Long,
    @field:NotNull(message = "Payer ID is required.")
    val payerId: UUID,
    @field:NotNull(message = "Expense date is required.")
    val expenseDate: LocalDate,
    @field:NotNull(message = "Split type is required.")
    val splitType: SplitType,
    @field:Size(max = 50, message = "Category cannot exceed 50 characters.")
    val category: String? = null,
    val notes: String? = null,
    @field:Size(max = 255, message = "Receipt URL cannot exceed 255 characters.")
    val receiptUrl: String? = null,
    @field:Valid
    @field:NotEmpty(message = "At least one participant is required.")
    val splits: List<ExpenseSplitRequestDTO>,
)

data class ExpenseSplitRequestDTO(
    @field:NotNull(message = "User ID is required.")
    val userId: UUID,
    @field:Min(value = 1, message = "Split amount must be greater than 0.")
    val amount: Long? = null,
)

data class ExpenseDetailDTO(
    val id: UUID,
    val groupId: UUID,
    val payerId: UUID,
    val title: String,
    val amount: Long,
    val splitType: SplitType,
    val category: String?,
    val expenseDate: LocalDate,
    val notes: String?,
    val receiptUrl: String?,
    val createdBy: UUID,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deleted: Boolean,
    val splits: List<ExpenseSplitDTO>,
)

/**
 * One person's share: [groupAmount] in the group's currency, and [targetAmount] in their own
 * ([targetCurrency]) at the [exchangeRate] saved with the expense. Both are in minor units.
 */
data class ExpenseSplitDTO(
    val id: UUID,
    val userId: UUID,
    val displayName: String,
    val groupAmount: Long,
    val targetAmount: Long,
    val targetCurrency: String,
    val exchangeRate: BigDecimal,
)

fun Expense.toDetailDTO(splits: List<ExpenseSplit>): ExpenseDetailDTO =
    ExpenseDetailDTO(
        id = this.id,
        groupId = this.group.id,
        payerId = this.payer.id,
        title = this.title,
        amount = this.amount,
        splitType = this.splitType,
        category = this.category,
        expenseDate = this.expenseDate,
        notes = this.notes,
        receiptUrl = this.receiptUrl,
        createdBy = this.createdBy.id,
        createdAt = this.createdAt,
        updatedAt = this.updatedAt,
        deleted = this.deletedAt != null,
        splits = splits.map { it.toDTO() },
    )

fun ExpenseSplit.toDTO(): ExpenseSplitDTO =
    ExpenseSplitDTO(
        id = this.id,
        userId = this.user.id,
        displayName = this.user.displayName,
        groupAmount = this.amount,
        targetAmount = this.targetAmount(),
        targetCurrency = this.targetCurrency,
        exchangeRate = this.exchangeRate,
    )

/** The share in the person's own currency, rounded down to whole minor units. */
private fun ExpenseSplit.targetAmount(): Long = (this.amount.toBigDecimal() * this.exchangeRate).toLong()

data class ExpenseSummaryDTO(
    val id: UUID,
    val groupId: UUID,
    val payerId: UUID,
    val title: String,
    val category: String?,
    val expenseDate: LocalDate,
    val amount: Long,
    val splitType: SplitType,
    val notes: String?,
    val yourShare: Long,
    val yourShareCurrency: String,
    val receiptUrl: String?,
    val createdBy: UUID,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deleted: Boolean,
)

fun Expense.toSummaryDTO(split: ExpenseSplit?): ExpenseSummaryDTO {
    val shareAmount = split?.targetAmount() ?: 0L

    val shareCurrency = split?.targetCurrency ?: ""

    return ExpenseSummaryDTO(
        id = this.id,
        groupId = this.group.id,
        payerId = this.payer.id,
        title = this.title,
        category = this.category,
        expenseDate = this.expenseDate,
        amount = this.amount,
        splitType = this.splitType,
        notes = this.notes,
        yourShare = shareAmount,
        yourShareCurrency = shareCurrency,
        receiptUrl = this.receiptUrl,
        createdBy = this.createdBy.id,
        createdAt = this.createdAt,
        updatedAt = this.updatedAt,
        deleted = this.deletedAt != null,
    )
}
