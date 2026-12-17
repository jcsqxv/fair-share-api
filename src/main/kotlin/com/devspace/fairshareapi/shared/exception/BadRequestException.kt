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
) : BadRequestException("GROUP_ARCHIVED", "Group with ID $id is archived and cannot be modified")

class UnsupportedCurrencyException(
    currency: String,
) : BadRequestException("UNSUPPORTED_CURRENCY", "Currency '$currency' is not supported")

class InvalidInviteException(
    reason: String,
) : BadRequestException("INVALID_INVITE", reason)

class GroupNotActiveException(
    id: Any,
) : BadRequestException("GROUP_NOT_ACTIVE", "Group with ID $id is not active")

class UnsettledBalanceException(
    val balance: Long,
) : BadRequestException("UNSETTLED_BALANCE", "Member has an unsettled balance of $balance")

class SplitAmountMismatchException(
    message: String = "The sum of the exact splits does not match the total expense amount.",
) : BadRequestException("SPLIT_AMOUNT_MISMATCH", message)

class InvalidSortException(
    allowed: Collection<String>,
) : BadRequestException("INVALID_SORT", "Unsupported sort field. Allowed fields: ${allowed.sorted().joinToString()}")
