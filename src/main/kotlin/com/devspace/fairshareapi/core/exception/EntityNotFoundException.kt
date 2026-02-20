package com.devspace.fairshareapi.core.exception

open class EntityNotFoundException(val code: String, message: String) : RuntimeException(message)

class GroupNotFoundException : EntityNotFoundException("GROUP_NOT_FOUND", "Group not found")

class ExpenseNotFoundException : EntityNotFoundException("EXPENSE_NOT_FOUND", "Expense not found")

class SettlementNotFoundException : EntityNotFoundException("SETTLEMENT_NOT_FOUND", "Settlement not found")

class MemberNotFoundException : EntityNotFoundException("MEMBER_NOT_FOUND", "Group member not found")

class UserNotFoundException : EntityNotFoundException("USER_NOT_FOUND", "User not found")
