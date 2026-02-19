package com.devspace.fairshareapi.features.expenses.repository

import com.devspace.fairshareapi.features.expenses.domain.ExpenseSplit
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface ExpenseSplitRepository : JpaRepository<ExpenseSplit, UUID> {
}
