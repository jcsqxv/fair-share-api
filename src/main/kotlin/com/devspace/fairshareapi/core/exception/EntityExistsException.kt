package com.devspace.fairshareapi.core.exception

open class EntityExistsException(val code: String, message: String) : RuntimeException(message)

class GroupAlreadyExistsException : EntityExistsException("GROUP_ALREADY_EXISTS", "Group already exists")

class ExpenseAlreadyExistsException : EntityExistsException("EXPENSE_ALREADY_EXISTS", "Expense already exists")

class SettlementAlreadyExistsException : EntityExistsException("SETTLEMENT_ALREADY_EXISTS", "Settlement already exists")

class MemberAlreadyExistsException : EntityExistsException("MEMBER_ALREADY_EXISTS", "Group member already exists")

class UserAlreadyExistsException : EntityExistsException("USER_ALREADY_EXISTS", "User already exists")

class PendingInvitationException : EntityExistsException("PENDING_INVITATION", "Pending invitation exists")
