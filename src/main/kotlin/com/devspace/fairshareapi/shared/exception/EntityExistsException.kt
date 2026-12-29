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

/** One more member, or one more group, than the limit allows. */
open class LimitReachedException(
    code: String,
    message: String,
) : EntityExistsException(code, message)

class GroupFullException(
    maximum: Int,
) : LimitReachedException("GROUP_FULL", "This group is full. A group can have up to $maximum people.")

class ApprovalGroupFullException(
    name: String,
) : LimitReachedException("APPROVAL_GROUP_FULL", "The group is full. Someone has to leave before $name can join.")

/** [canArchive] is whether the person is an admin of one of their groups, who can archive it. */
class GroupLimitReachedException(
    maximum: Int,
    canArchive: Boolean,
) : LimitReachedException(
        "GROUP_LIMIT_REACHED",
        "You're in $maximum groups, which is the most. Leave ${if (canArchive) "or archive " else ""}one first.",
    )

class MemberGroupLimitReachedException(
    name: String,
) : LimitReachedException("MEMBER_GROUP_LIMIT_REACHED", "$name can't join another group right now.")

class PendingSettlementException(
    recipientName: String,
) : EntityExistsException(
        "PENDING_SETTLEMENT",
        "You already have a pending settlement with $recipientName in this group. Wait for it to be confirmed or cancel it.",
    )
