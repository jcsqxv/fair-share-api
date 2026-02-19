package com.devspace.fairshareapi.features.expenses.repository

import com.devspace.fairshareapi.features.expenses.domain.Expense
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface ExpenseRepository : JpaRepository<Expense, UUID> {
}
