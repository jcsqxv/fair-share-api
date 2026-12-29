package com.devspace.fairshareapi.shared.exception

open class EntityExistsException(
    val code: String,
    message: String,
) : RuntimeException(message)

class GroupAlreadyExistsException(
    id: Any,
) : EntityExistsException("GROUP_ALREADY_EXISTS", "Group with ID $id already exists")

class ExpenseAlreadyExistsException(
    id: Any,
) : EntityExistsException("EXPENSE_ALREADY_EXISTS", "Expense with ID $id already exists")

class SettlementAlreadyExistsException(
    id: Any,
) : EntityExistsException("SETTLEMENT_ALREADY_EXISTS", "Settlement with ID $id already exists")

class MemberAlreadyExistsException(
    id: Any,
) : EntityExistsException("MEMBER_ALREADY_EXISTS", "Group member with ID $id already exists")

class UserAlreadyExistsException(
    id: Any,
) : EntityExistsException("USER_ALREADY_EXISTS", "User with identifier $id already exists")

class PendingInvitationException(
    groupId: Any,
    email: String,
) : EntityExistsException("PENDING_INVITATION", "Pending invitation for $email to group $groupId already exists")

class PhotoAlreadyAddedException : EntityExistsException("PHOTO_ALREADY_ADDED", "This photo is already on the expense.")

/** An edit made on a version that is no longer the current one. */
class EditConflictException(
    what: String,
    action: String = "editing",
) : EntityExistsException("EDIT_CONFLICT", "This $what has changed since you opened it. Open it again before $action it.")

class PendingSettlementException(
    recipientName: String,
) : EntityExistsException(
        "PENDING_SETTLEMENT",
        "You already have a pending settlement with $recipientName in this group. Wait for it to be confirmed or cancel it.",
    )
