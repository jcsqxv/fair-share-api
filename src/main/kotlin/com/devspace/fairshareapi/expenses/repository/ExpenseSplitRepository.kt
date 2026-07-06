package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.expenses.domain.ExpenseSplit
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface ExpenseSplitRepository : JpaRepository<ExpenseSplit, UUID>
