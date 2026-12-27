package com.devspace.fairshareapi.expenses.repository

import com.devspace.fairshareapi.BaseIntegrationTest
import com.devspace.fairshareapi.expenses.domain.Expense
import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.init.ScriptUtils
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

/**
 * Flyway applies V34 once at startup, before any test data exists, so this test
 * re-runs the script against rows inserted here. The script is idempotent.
 */
@Transactional
class BlankExpenseCategoryMigrationTest : BaseIntegrationTest() {
    @Autowired
    lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var groupRepository: GroupRepository

    @Autowired
    lateinit var expenseRepository: ExpenseRepository

    @Test
    fun `V34 turns empty categories into none, on deleted expenses too, and changes nothing else`() {
        val ama = userRepository.save(User(email = "ama-${UUID.randomUUID()}@example.com", displayName = "Ama"))
        val group = groupRepository.save(Group(name = "Flat", currency = "USD", createdBy = ama))
        val empty = saveExpense(group, ama, "")
        val emptyDeleted = saveExpense(group, ama, "", deletedAt = Instant.now())
        val food = saveExpense(group, ama, "Food")
        val none = saveExpense(group, ama, null)
        expenseRepository.flush()
        val before = listOf(empty, emptyDeleted, food, none).map(::row)

        jdbcTemplate.execute { connection: java.sql.Connection ->
            ScriptUtils.executeSqlScript(connection, ClassPathResource("db/migration/V34__blank_expense_categories.sql"))
        }

        assertThat(listOf(empty, emptyDeleted, food, none).map(::row))
            .isEqualTo(before.map { if (it["category"] == "") it + ("category" to null) else it })
        assertThat(row(empty)["category"]).isNull()
        assertThat(row(emptyDeleted)["category"]).isNull()
    }

    private fun row(id: UUID): Map<String, Any?> =
        jdbcTemplate.queryForMap("SELECT id, title, category, updated_at, deleted_at FROM expenses WHERE id = ?", id).toMap()

    private fun saveExpense(
        group: Group,
        createdBy: User,
        category: String?,
        deletedAt: Instant? = null,
    ): UUID =
        expenseRepository
            .save(
                Expense(
                    group = group,
                    title = "Dinner",
                    amount = 900,
                    splitType = SplitType.EQUAL,
                    category = category,
                    notes = null,
                    createdBy = createdBy,
                    deletedAt = deletedAt,
                ),
            ).id
}
