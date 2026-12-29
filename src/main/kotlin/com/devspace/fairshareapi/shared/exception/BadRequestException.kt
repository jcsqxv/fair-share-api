package com.devspace.fairshareapi.shared.exception

open class BadRequestException(
    val code: String,
    message: String,
) : RuntimeException(message)

class BusinessRuleException(
    message: String,
) : BadRequestException("BUSINESS_RULE_VIOLATION", message)

class ArchivedGroupException(
    id: Any,
) : BadRequestException("ARCHIVED_GROUP", "Group with ID $id is archived and cannot be modified")

class UnsupportedCurrencyException(
    currency: String,
) : BadRequestException("UNSUPPORTED_CURRENCY", "Currency '$currency' is not supported")

class InvalidInviteException(
    reason: String,
) : BadRequestException("INVALID_INVITE", reason)

class UnsettledBalanceException(
    val balance: Long,
) : BadRequestException("UNSETTLED_BALANCE", "Member has an unsettled balance of $balance")

class SplitAmountMismatchException(
    message: String = "The sum of the exact splits does not match the total expense amount.",
) : BadRequestException("SPLIT_AMOUNT_MISMATCH", message)

class InvalidSortException(
    allowed: Collection<String>,
) : BadRequestException("INVALID_SORT", "Unsupported sort field. Allowed fields: ${allowed.sorted().joinToString()}")

/**
 * A member named on a pending settlement can't leave or be removed: once gone they could never confirm,
 * dispute or cancel it. [self] says whether the caller is that member.
 */
class PendingSettlementsException(
    val count: Long,
    self: Boolean,
) : BadRequestException(
        "PENDING_SETTLEMENTS",
        pendingSettlementsMessage(count, self),
    )

private fun pendingSettlementsMessage(
    count: Long,
    self: Boolean,
): String {
    val settlements = if (count == 1L) "1 pending settlement" else "$count pending settlements"
    val them = if (count == 1L) "it" else "them"
    return if (self) {
        "You have $settlements in this group. Confirm, dispute or cancel $them before leaving."
    } else {
        "This member has $settlements in this group. They must be confirmed, disputed or cancelled before the member can be removed."
    }
}

/** A change its current status doesn't allow, such as confirming a settlement that is no longer pending. */
class InvalidStateTransitionException(
    message: String,
) : BadRequestException("INVALID_STATE_TRANSITION", message)

/** The most that can be settled is the smaller of what the payer owes and what the recipient is owed. */
class SettlementExceedsBalanceException(
    val maximum: Long,
    message: String = "A settlement can't be more than the payer owes or the recipient is owed. The most you can settle now is $maximum.",
) : BadRequestException("SETTLEMENT_EXCEEDS_BALANCE", message)

class PhotoLimitReachedException(
    val maximum: Int,
) : BadRequestException(
        "PHOTO_LIMIT_REACHED",
        "An expense can have at most $maximum photos. Remove one to add another.",
    )

/** Someone who has settled up since an expense was added, or last changed for them, can't object to it. */
class AlreadySettledUpException :
    BadRequestException("ALREADY_SETTLED_UP", "You have settled up since this expense was added or last changed for you.")

/** A change, such as restoring an expense, would give people a balance they can no longer settle, as they have left. [names] is who. */
class FormerMemberBalanceException(
    val names: List<String>,
    refused: String = "This expense can't be restored",
) : BadRequestException(
        "FORMER_MEMBER_BALANCE",
        "$refused because it would change the balance of ${names.joinToString(", ")}, " +
            "who ${if (names.size == 1) "is" else "are"} no longer in the group.",
    )

/** One group that keeps a person from deleting their account, and why. */
data class DeletionBlocker(
    val groupId: java.util.UUID,
    val reason: String,
)

/** Deleting an account leaves every group, so whatever would block leaving one blocks it. */
class AccountDeletionBlockedException(
    val blockers: List<DeletionBlocker>,
) : BadRequestException(
        "ACCOUNT_DELETION_BLOCKED",
        "Your account can't be deleted until ${blockers.size} group(s) are sorted out; see details.",
    )
