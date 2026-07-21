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
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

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
    @field:Min(value = 0, message = "Split amount cannot be negative.")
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
    val splits: List<ExpenseSplitDTO>,
)

data class ExpenseSplitDTO(
    val id: UUID,
    val userId: UUID,
    val amount: Long,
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
        splits = splits.map { it.toDTO() },
    )

fun ExpenseSplit.toDTO(): ExpenseSplitDTO =
    ExpenseSplitDTO(
        id = this.id,
        userId = this.user.id,
        amount = this.amount,
        targetCurrency = this.targetCurrency,
        exchangeRate = this.exchangeRate,
    )
