package com.devspace.fairshareapi.expenses.dto

import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.ExpensePayer
import com.devspace.fairshareapi.expenses.domain.ExpensePhoto
import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.objections.dto.ExpenseObjectionDTO
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.shared.SearchPattern
import com.devspace.fairshareapi.shared.openapi.MINOR_UNITS
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.shared.validation.NoControlCharacters
import com.devspace.fairshareapi.shared.validation.SingleLine
import com.devspace.fairshareapi.users.dto.UserSummaryDTO
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.format.annotation.DateTimeFormat
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class ExpenseFilterRequest(
    /** Matches in any case. */
    val category: String? = null,
    /** Expenses this person paid any part of. */
    val payerId: UUID? = null,
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val fromDate: LocalDate? = null,
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    val toDate: LocalDate? = null,
    val includeDeleted: Boolean = false,
    @field:Parameter(
        description =
            "Any part of the title, the category, the notes or the name of someone who paid, in any case. " +
                "Empty means no search.",
    )
    @field:SingleLine
    @field:Size(max = SearchPattern.MAX_LENGTH, message = "A search can't be longer than 100 characters.")
    val q: String? = null,
)

data class ExpenseRequest(
    @field:SingleLine
    @field:NotBlank(message = "Title is required.")
    @field:Size(min = 1, max = 120, message = "Title must be between 1 and 120 characters.")
    val title: String,
    /** In minor units of [currency]: GHS 2375.79 is 237579, JPY 1500 is 1500. */
    @field:Min(value = 1, message = "Amount must be greater than 0.")
    @field:Max(value = MAX_AMOUNT, message = "Amount cannot exceed 1,000,000,000,000 minor units.")
    @field:Schema(description = MINOR_UNITS)
    val amount: Long,
    /** The currency [amount] and exact shares are in. Leave it out for the group's currency. */
    @field:Pattern(regexp = "^[A-Za-z]{3}$", message = "Currency must be a 3-letter code.")
    val currency: String? = null,
    /**
     * Who paid, in [currency]. One payer's amount can be left out and means the whole [amount]; with
     * several, every amount is required and they add up to [amount]. Leave it out with [eachPaidOwnShare].
     */
    @field:Valid
    val payers: List<ExpensePayerRequestDTO>? = null,
    /** Everyone paid their own share, as with rent each person pays the landlord: the payers are the shares. */
    val eachPaidOwnShare: Boolean = false,
    @field:NotNull(message = "Expense date is required.")
    val expenseDate: LocalDate,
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
    companion object {
        /** 10^12 minor units: large enough for any real expense, small enough that sums never overflow. */
        const val MAX_AMOUNT = 1_000_000_000_000L
    }
}

data class ExpensePayerRequestDTO(
    @field:NotNull(message = "User ID is required.")
    val userId: UUID,
    @field:Min(value = 1, message = "Payer amount must be greater than 0.")
    @field:Max(value = ExpenseRequest.MAX_AMOUNT, message = "Payer amount cannot exceed 1,000,000,000,000 minor units.")
    @field:Schema(description = MINOR_UNITS)
    val amount: Long? = null,
)

data class ExpenseSplitRequestDTO(
    @field:NotNull(message = "User ID is required.")
    val userId: UUID,
    @field:Min(value = 1, message = "Split amount must be greater than 0.")
    @field:Max(value = ExpenseRequest.MAX_AMOUNT, message = "Split amount cannot exceed 1,000,000,000,000 minor units.")
    @field:Schema(description = MINOR_UNITS)
    val amount: Long? = null,
)

data class ExpenseDetailDTO(
    val id: UUID,
    val groupId: UUID,
    val payers: List<ExpensePayerDTO>,
    val title: String,
    @field:Schema(description = MINOR_UNITS)
    val originalAmount: Long,
    val originalCurrency: String,
    @field:Schema(description = MINOR_UNITS)
    val groupAmount: Long,
    val groupCurrency: String,
    val exchangeRate: BigDecimal,
    val rateDate: LocalDate,
    val splitType: SplitType,
    val category: String?,
    val expenseDate: LocalDate,
    val notes: String?,
    val createdBy: UserSummaryDTO,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deleted: Boolean,
    val splits: List<ExpenseSplitDTO>,
    /** Oldest first. */
    val photos: List<ExpensePhotoDTO>,
    /** The recurring expense that created this expense; null for one added by hand. */
    val recurringExpenseId: UUID? = null,
    /** When it was deleted; null when it isn't. */
    val deletedAt: Instant? = null,
    /** Who deleted it; null when it isn't deleted, and for some deleted long ago. */
    val deletedBy: UserSummaryDTO? = null,
    // The default is for replaying the stored response of an expense added before versions: a new one is at 1
    @field:Schema(
        description = "Goes up each time the content changes. Send it back when editing.",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val version: Long = 1,
    @field:Schema(
        description = "How much of the expense is on hold, in the group's currency. $MINOR_UNITS",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val groupAmountOnHold: Long = 0,
    @field:Schema(description = "Whether the caller may object to the expense now.", requiredMode = Schema.RequiredMode.REQUIRED)
    val canObject: Boolean = false,
    @field:Schema(description = "Every objection to it, ended ones too, oldest first.", requiredMode = Schema.RequiredMode.REQUIRED)
    val objections: List<ExpenseObjectionDTO> = emptyList(),
    @field:Schema(description = "How many comments it has, without deleted ones.", requiredMode = Schema.RequiredMode.REQUIRED)
    val commentCount: Long = 0,
    // The default is for replaying the stored response of an expense added before comments: one just added takes them
    @field:Schema(
        description = "Whether the caller may comment on it now: not when it is deleted or the group is archived.",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val canComment: Boolean = true,
)

/**
 * What one person paid: [originalAmount] in the expense's original currency, [groupAmount] in the group's.
 */
data class ExpensePayerDTO(
    val userId: UUID,
    val displayName: String,
    @field:Schema(description = MINOR_UNITS)
    val originalAmount: Long,
    @field:Schema(description = MINOR_UNITS)
    val groupAmount: Long,
    @field:Schema(description = PART_ON_HOLD, requiredMode = Schema.RequiredMode.REQUIRED)
    val groupAmountOnHold: Long = 0,
)

private const val PART_ON_HOLD = "How much of `groupAmount` is on hold, and so counts in no balance. $MINOR_UNITS"

fun ExpensePayer.toDTO(): ExpensePayerDTO =
    ExpensePayerDTO(
        userId = this.user.id,
        displayName = this.user.displayName,
        originalAmount = this.originalAmount,
        groupAmount = this.amount,
        groupAmountOnHold = this.onHold,
    )

/**
 * One person's share: [originalAmount] in the expense's original currency, [groupAmount] in the
 * group's currency, and [targetAmount] in their own ([targetCurrency]) at the [exchangeRate] saved
 * with the expense. All are in minor units.
 */
data class ExpenseSplitDTO(
    val id: UUID,
    val userId: UUID,
    val displayName: String,
    @field:Schema(description = MINOR_UNITS)
    val originalAmount: Long,
    @field:Schema(description = MINOR_UNITS)
    val groupAmount: Long,
    @field:Schema(description = MINOR_UNITS)
    val targetAmount: Long,
    val targetCurrency: String,
    val exchangeRate: BigDecimal,
    @field:Schema(description = PART_ON_HOLD, requiredMode = Schema.RequiredMode.REQUIRED)
    val groupAmountOnHold: Long = 0,
)

/** A photo on an expense. [url]: a presigned link, made for this response. */
data class ExpensePhotoDTO(
    val id: UUID,
    val url: String,
    val addedBy: UserSummaryDTO,
    val addedAt: Instant,
)

fun ExpensePhoto.toDTO(imageUrls: ImageUrls): ExpensePhotoDTO =
    ExpensePhotoDTO(
        id = this.id,
        url = imageUrls.presigned(this.photoKey)!!,
        addedBy = UserSummaryDTO(this.addedBy, imageUrls.avatar(this.addedBy)),
        addedAt = this.addedAt,
    )

fun Expense.toDetailDTO(
    payers: List<ExpensePayer>,
    splits: List<ExpenseSplit>,
    photos: List<ExpensePhoto>,
    imageUrls: ImageUrls,
): ExpenseDetailDTO =
    ExpenseDetailDTO(
        id = this.id,
        groupId = this.group.id,
        payers = payers.map { it.toDTO() },
        title = this.title,
        originalAmount = this.originalAmount,
        originalCurrency = this.originalCurrency,
        groupAmount = this.amount,
        groupCurrency = this.group.currency,
        exchangeRate = this.exchangeRate,
        rateDate = this.rateDate,
        splitType = this.splitType,
        category = this.category,
        expenseDate = this.expenseDate,
        notes = this.notes,
        createdBy = UserSummaryDTO(this.createdBy, imageUrls.avatar(this.createdBy)),
        createdAt = this.createdAt,
        updatedAt = this.updatedAt,
        deleted = this.deletedAt != null,
        splits = splits.map { it.toDTO() },
        photos = photos.map { it.toDTO(imageUrls) },
        recurringExpenseId = this.recurringExpenseId,
        deletedAt = this.deletedAt,
        deletedBy = this.deletedBy?.let { UserSummaryDTO(it, imageUrls.avatar(it)) },
        version = this.version,
        groupAmountOnHold = payers.sumOf { it.onHold },
        canComment = this.deletedAt == null && this.group.status == GroupStatus.ACTIVE,
    )

fun ExpenseSplit.toDTO(): ExpenseSplitDTO =
    ExpenseSplitDTO(
        id = this.id,
        userId = this.user.id,
        displayName = this.user.displayName,
        originalAmount = this.originalAmount,
        groupAmount = this.amount,
        targetAmount = this.targetAmount(),
        targetCurrency = this.targetCurrency,
        exchangeRate = this.exchangeRate,
        groupAmountOnHold = this.onHold,
    )

/** The share in the person's own currency, rounded down to whole minor units. */
private fun ExpenseSplit.targetAmount(): Long = (this.amount.toBigDecimal() * this.exchangeRate).toLong()

/**
 * An expense in the list. [yourGroupShare] is the caller's share in the group's currency, and [yourShare] the
 * same share in their own ([yourShareCurrency]). When they aren't part of the expense both are 0 and
 * the currency is null; a very small expense can also give someone in it a share of 0.
 */
data class ExpenseSummaryDTO(
    val id: UUID,
    val groupId: UUID,
    val payers: List<ExpensePayerDTO>,
    val title: String,
    val category: String?,
    val expenseDate: LocalDate,
    @field:Schema(description = MINOR_UNITS)
    val originalAmount: Long,
    val originalCurrency: String,
    @field:Schema(description = MINOR_UNITS)
    val groupAmount: Long,
    val groupCurrency: String,
    val splitType: SplitType,
    val notes: String?,
    @field:Schema(description = MINOR_UNITS)
    val yourGroupShare: Long,
    @field:Schema(description = MINOR_UNITS)
    val yourShare: Long,
    val yourShareCurrency: String?,
    val createdBy: UserSummaryDTO,
    val createdAt: Instant,
    val updatedAt: Instant,
    val deleted: Boolean,
    /** The recurring expense that created this expense; null for one added by hand. */
    val recurringExpenseId: UUID?,
    /** When it was deleted; null when it isn't. */
    val deletedAt: Instant?,
    /** Who deleted it; null when it isn't deleted, and for some deleted long ago. */
    val deletedBy: UserSummaryDTO?,
    @field:Schema(
        description = "How much of the expense is on hold, in the group's currency; 0 when nothing is. $MINOR_UNITS",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val groupAmountOnHold: Long = 0,
    @field:Schema(description = "How many comments it has, without deleted ones.", requiredMode = Schema.RequiredMode.REQUIRED)
    val commentCount: Long = 0,
)

/** [creator] and [deleter] are passed in, as reading them from each expense would add a query for every person on the page. */
fun Expense.toSummaryDTO(
    payers: List<ExpensePayer>,
    split: ExpenseSplit?,
    creator: UserSummaryDTO,
    deleter: UserSummaryDTO?,
    commentCount: Long,
): ExpenseSummaryDTO =
    ExpenseSummaryDTO(
        id = this.id,
        groupId = this.group.id,
        payers = payers.map { it.toDTO() },
        title = this.title,
        category = this.category,
        expenseDate = this.expenseDate,
        originalAmount = this.originalAmount,
        originalCurrency = this.originalCurrency,
        groupAmount = this.amount,
        groupCurrency = this.group.currency,
        splitType = this.splitType,
        notes = this.notes,
        yourGroupShare = split?.amount ?: 0L,
        yourShare = split?.targetAmount() ?: 0L,
        yourShareCurrency = split?.targetCurrency,
        createdBy = creator,
        createdAt = this.createdAt,
        updatedAt = this.updatedAt,
        deleted = this.deletedAt != null,
        recurringExpenseId = this.recurringExpenseId,
        deletedAt = this.deletedAt,
        deletedBy = deleter,
        groupAmountOnHold = payers.sumOf { it.onHold },
        commentCount = commentCount,
    )
