package com.devspace.fairshareapi.shared.exception

open class EntityNotFoundException(
    val code: String,
    message: String,
) : RuntimeException(message)

class GroupNotFoundException(
    id: Any,
) : EntityNotFoundException("GROUP_NOT_FOUND", "Group with ID $id not found")

/** Never names the code that was sent: an error shouldn't repeat a secret. */
class InviteNotFoundException(
    message: String = "This invite link is not valid.",
) : EntityNotFoundException("INVITE_NOT_FOUND", message)

class ExpenseNotFoundException(
    id: Any,
) : EntityNotFoundException("EXPENSE_NOT_FOUND", "Expense with ID $id not found")

class PhotoNotFoundException(
    id: Any,
) : EntityNotFoundException("PHOTO_NOT_FOUND", "Photo with ID $id not found on this expense")

class ObjectionNotFoundException(
    id: Any,
) : EntityNotFoundException("OBJECTION_NOT_FOUND", "Objection with ID $id not found on this expense")

class CommentNotFoundException(
    id: Any,
) : EntityNotFoundException("COMMENT_NOT_FOUND", "Comment with ID $id not found here")

class RecurringExpenseNotFoundException(
    id: Any,
) : EntityNotFoundException("RECURRING_EXPENSE_NOT_FOUND", "Recurring expense with ID $id not found")

class PaymentDetailNotFoundException(
    id: Any,
) : EntityNotFoundException("PAYMENT_DETAIL_NOT_FOUND", "Payment detail with ID $id not found")

class SettlementNotFoundException(
    id: Any,
) : EntityNotFoundException("SETTLEMENT_NOT_FOUND", "Settlement with ID $id not found")

class MemberNotFoundException(
    id: Any,
) : EntityNotFoundException("MEMBER_NOT_FOUND", "Group member with ID $id not found")

class UserNotFoundException(
    id: Any,
) : EntityNotFoundException("USER_NOT_FOUND", "User with identifier $id not found")

class NotificationNotFoundException(
    id: Any,
) : EntityNotFoundException("NOTIFICATION_NOT_FOUND", "Notification with ID $id not found")

class JoinRequestNotFoundException(
    id: Any,
) : EntityNotFoundException("JOIN_REQUEST_NOT_FOUND", "Join request with ID $id not found")
