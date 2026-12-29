package com.devspace.fairshareapi.expenses.balances.service

import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.shared.security.ApiSecurityTestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

/** Group and pairwise balances derived from expenses and confirmed settlements. */
class BalanceDerivationIntegrationTest : ApiSecurityTestBase() {
    @Autowired
    private lateinit var balanceService: BalanceService

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    private lateinit var ama: TestUser
    private lateinit var kofi: TestUser
    private lateinit var yaw: TestUser
    private lateinit var group: Group

    @BeforeEach
    fun setUp() {
        ama = createUser("Ama")
        kofi = createUser("Kofi")
        yaw = createUser("Yaw")
        group = createGroup(ama, kofi, yaw)
    }

    /**
     * Other suites delete every group through the repositories, which can't see soft-deleted rows and
     * know nothing of settlements, so this test removes its own rows.
     */
    @AfterEach
    fun tearDown() {
        val groups = listOf(ama, kofi, yaw).map { it.id }.toTypedArray()
        val inGroups = "SELECT group_id FROM group_members WHERE user_id = ANY (?)"
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update("DELETE FROM settlements WHERE group_id IN ($inGroups)", groups)
            jdbcTemplate.update("DELETE FROM expenses WHERE group_id IN ($inGroups)", groups)
        }
    }

    @Test
    fun `a group with no expenses has no balances and no debts`() {
        assertThat(balanceService.deriveBalances(group.id)).isEmpty()
        assertThat(balanceService.deriveRawBilateralBalances(group.id)).isEmpty()
    }

    @Test
    fun `the payer is owed everyone else's share`() {
        addExpense(payer = ama, ama to 300, kofi to 300, yaw to 300)

        assertThat(balanceService.deriveBalances(group.id))
            .isEqualTo(mapOf(ama.id to 600L, kofi.id to -300L, yaw.id to -300L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id))
            .containsExactlyInAnyOrder(PairBalance(kofi.id, ama.id, 300), PairBalance(yaw.id, ama.id, 300))
    }

    @Test
    fun `a payer outside the split is owed the whole amount`() {
        addExpense(payer = ama, kofi to 700, yaw to 300)

        assertThat(balanceService.deriveBalances(group.id))
            .isEqualTo(mapOf(ama.id to 1000L, kofi.id to -700L, yaw.id to -300L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id))
            .containsExactlyInAnyOrder(PairBalance(kofi.id, ama.id, 700), PairBalance(yaw.id, ama.id, 300))
    }

    @Test
    fun `debts between two people who paid for each other are netted`() {
        addExpense(payer = ama, ama to 500, kofi to 500)
        addExpense(payer = kofi, ama to 200, kofi to 200)
        addExpense(payer = yaw, kofi to 150, yaw to 150)

        assertThat(balanceService.deriveBalances(group.id))
            .isEqualTo(mapOf(ama.id to 300L, kofi.id to -450L, yaw.id to 150L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id))
            .containsExactlyInAnyOrder(PairBalance(kofi.id, ama.id, 300), PairBalance(kofi.id, yaw.id, 150))
    }

    @Test
    fun `deleted expenses and deleted shares don't count`() {
        addExpense(payer = ama, ama to 500, kofi to 500)
        addExpense(payer = kofi, ama to 900, kofi to 900, deleted = true)
        addExpense(payer = yaw, yaw to 200, kofi to 200, deletedShare = ama to 400)

        assertThat(balanceService.deriveBalances(group.id))
            .isEqualTo(mapOf(ama.id to 500L, kofi.id to -700L, yaw.id to 200L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id))
            .containsExactlyInAnyOrder(PairBalance(kofi.id, ama.id, 500), PairBalance(kofi.id, yaw.id, 200))
    }

    @Test
    fun `only confirmed settlements count, and they reduce what the payer owes the recipient`() {
        addExpense(payer = ama, ama to 500, kofi to 500, yaw to 500)
        addSettlement(from = kofi, to = ama, amount = 200, status = "CONFIRMED")
        listOf("PENDING", "DISPUTED", "CANCELLED").forEach { addSettlement(from = yaw, to = ama, amount = 500, status = it) }

        assertThat(balanceService.deriveBalances(group.id))
            .isEqualTo(mapOf(ama.id to 800L, kofi.id to -300L, yaw.id to -500L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id))
            .containsExactlyInAnyOrder(PairBalance(kofi.id, ama.id, 300), PairBalance(yaw.id, ama.id, 500))
    }

    @Test
    fun `each person's totals say how their balance came about`() {
        addExpense(payer = ama, ama to 500, kofi to 500, yaw to 500)
        addExpense(payer = kofi, ama to 200, kofi to 100)
        addExpense(payer = yaw, ama to 900, yaw to 900, deleted = true)
        addSettlement(from = kofi, to = ama, amount = 200, status = "CONFIRMED")
        listOf("PENDING", "DISPUTED", "CANCELLED").forEach { addSettlement(from = yaw, to = ama, amount = 500, status = it) }

        val totals = balanceService.deriveTotals(group.id)

        assertThat(totals).isEqualTo(
            mapOf(
                ama.id to PersonTotals(paid = 1500, share = 700, sent = 0, received = 200),
                kofi.id to PersonTotals(paid = 300, share = 600, sent = 200, received = 0),
                yaw.id to PersonTotals(paid = 0, share = 500, sent = 0, received = 0),
            ),
        )
        assertThat(totals.mapValues { it.value.balance }).isEqualTo(mapOf(ama.id to 600L, kofi.id to -100L, yaw.id to -500L))
        assertThat(totals.mapValues { it.value.balance }).isEqualTo(balanceService.deriveBalances(group.id))
    }

    @Test
    fun `several groups' totals can be read together, each on its own`() {
        val other = createGroup(ama, kofi)
        val quiet = createGroup(ama, yaw)
        addExpense(payer = ama, ama to 500, kofi to 500)
        addSettlement(from = kofi, to = ama, amount = 200, status = "CONFIRMED")
        jdbcTemplate.update("UPDATE expenses SET group_id = ? WHERE group_id = ?", other.id, group.id)

        val totals = balanceService.deriveTotals(listOf(group.id, other.id, quiet.id))

        assertThat(totals.keys).containsExactlyInAnyOrder(group.id, other.id)
        assertThat(totals[group.id]).isEqualTo(balanceService.deriveTotals(group.id))
        assertThat(totals[other.id]!!.mapValues { it.value.balance }).isEqualTo(mapOf(ama.id to 500L, kofi.id to -500L))
        assertThat(balanceService.deriveTotals(emptyList())).isEmpty()
    }

    @Test
    fun `paying more than owed turns the debt around`() {
        addExpense(payer = ama, ama to 500, kofi to 500)
        addSettlement(from = kofi, to = ama, amount = 700, status = "CONFIRMED")

        assertThat(balanceService.deriveBalances(group.id)).isEqualTo(mapOf(ama.id to -200L, kofi.id to 200L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id)).containsExactly(PairBalance(ama.id, kofi.id, 200))
    }

    @Test
    fun `a settled group nets to zero for everyone and owes nothing`() {
        addExpense(payer = ama, ama to 500, kofi to 500)
        addSettlement(from = kofi, to = ama, amount = 500, status = "CONFIRMED")

        assertThat(balanceService.deriveBalances(group.id)).isEqualTo(mapOf(ama.id to 0L, kofi.id to 0L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id)).isEmpty()
    }

    @Test
    fun `an expense entered in another currency counts at its group-currency amount`() {
        addExpense(payer = ama, ama to 4600, kofi to 4600, originalCurrency = "GHS", originalAmount = 120000)

        assertThat(balanceService.deriveBalances(group.id)).isEqualTo(mapOf(ama.id to 4600L, kofi.id to -4600L))
    }

    @Test
    fun `balances always add up to zero, and the debts rebuild each person's balance`() {
        addExpense(payer = ama, ama to 334, kofi to 333, yaw to 333)
        addExpense(payer = kofi, kofi to 1250, yaw to 750)
        addExpense(payer = yaw, ama to 99, yaw to 1)
        addSettlement(from = yaw, to = kofi, amount = 400, status = "CONFIRMED")

        val balances = balanceService.deriveBalances(group.id)
        val debts = balanceService.deriveRawBilateralBalances(group.id)

        assertThat(balances.values.sum()).isZero()
        val rebuilt = mutableMapOf<UUID, Long>()
        debts.forEach {
            rebuilt.merge(it.creditorId, it.amount, Long::plus)
            rebuilt.merge(it.debtorId, -it.amount, Long::plus)
        }
        assertThat(rebuilt.filterValues { it != 0L }).isEqualTo(balances.filterValues { it != 0L })
        assertThat(debts).allSatisfy { assertThat(it.amount).isPositive() }
    }

    @Test
    fun `balances and debts can be read together from one snapshot`() {
        addExpense(payer = ama, ama to 500, kofi to 500)
        addSettlement(from = kofi, to = ama, amount = 100, status = "CONFIRMED")

        val together = balanceService.deriveGroupBalances(group.id)

        assertThat(together.balances).isEqualTo(balanceService.deriveBalances(group.id))
        assertThat(together.debts).isEqualTo(balanceService.deriveRawBilateralBalances(group.id))
    }

    @Test
    fun `balances read together with the debts are the same as on their own, whatever is in the group`() {
        val esi = createUser("Esi")
        groupMemberRepository.save(GroupMember(group = group, user = esi.user, role = MemberRole.MEMBER, status = MemberStatus.ACTIVE))
        addExpense(payer = null, ama to 334, kofi to 333, yaw to 333, payers = listOf(kofi to 700, yaw to 300))
        addExpense(payer = null, ama to 101, kofi to 100, esi to 99, payers = listOf(ama to 150, esi to 150))
        val disputed = addExpense(payer = null, ama to 400, kofi to 300, yaw to 200, payers = listOf(ama to 600, yaw to 300))
        hold(disputed, shares = listOf(kofi to 300), payers = listOf(ama to 200, yaw to 100))
        addExpense(payer = ama, kofi to 5000, yaw to 5000, deleted = true)
        addExpense(payer = yaw, yaw to 200, kofi to 200, deletedShare = ama to 400)
        addSettlement(from = ama, to = kofi, amount = 120, status = "CONFIRMED")
        addSettlement(from = ama, to = kofi, amount = 30, status = "CONFIRMED")
        listOf("PENDING", "DISPUTED").forEach { addSettlement(from = kofi, to = yaw, amount = 70, status = it) }
        // Esi is owed 51, is paid back, and leaves
        addSettlement(from = kofi, to = esi, amount = 51, status = "CONFIRMED")
        jdbcTemplate.update(
            "UPDATE group_members SET status = 'LEFT', left_at = joined_at WHERE group_id = ? AND user_id = ?",
            group.id,
            esi.id,
        )

        val together = balanceService.deriveGroupBalances(group.id)

        assertThat(together.balances).isEqualTo(balanceService.deriveBalances(group.id))
        assertThat(together.debts).isEqualTo(balanceService.deriveRawBilateralBalances(group.id))
        assertThat(together.balances)
            .isEqualTo(mapOf(ama.id to -135L, kofi.id to -32L, yaw.id to 167L, esi.id to 0L))
    }

    @Test
    fun `when several people pay, those who paid less than their share owe those who paid more`() {
        // Dinner of 900: Ama paid 600 and Kofi 300; shares are Ama 100, Kofi 200, Yaw 600
        addExpense(payer = null, ama to 100, kofi to 200, yaw to 600, payers = listOf(ama to 600, kofi to 300))

        assertThat(balanceService.deriveBalances(group.id))
            .isEqualTo(mapOf(ama.id to 500L, kofi.id to 100L, yaw.id to -600L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id))
            .containsExactlyInAnyOrder(PairBalance(yaw.id, ama.id, 500), PairBalance(yaw.id, kofi.id, 100))
    }

    @Test
    fun `a bill everyone paid their own part of leaves no one owing`() {
        addExpense(payer = null, ama to 500, kofi to 500, payers = listOf(ama to 500, kofi to 500))

        assertThat(balanceService.deriveBalances(group.id)).isEqualTo(mapOf(ama.id to 0L, kofi.id to 0L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id)).isEmpty()
    }

    @Test
    fun `debts from several shared bills and settlements still rebuild each person's balance`() {
        addExpense(payer = null, ama to 334, kofi to 333, yaw to 333, payers = listOf(kofi to 700, yaw to 300))
        addExpense(payer = null, ama to 101, kofi to 100, yaw to 99, payers = listOf(ama to 150, yaw to 150))
        addExpense(payer = kofi, kofi to 1250, yaw to 750)
        addSettlement(from = ama, to = kofi, amount = 200, status = "CONFIRMED")

        val balances = balanceService.deriveBalances(group.id)
        val debts = balanceService.deriveRawBilateralBalances(group.id)

        assertThat(balances.values.sum()).isZero()
        val rebuilt = mutableMapOf<UUID, Long>()
        debts.forEach {
            rebuilt.merge(it.creditorId, it.amount, Long::plus)
            rebuilt.merge(it.debtorId, -it.amount, Long::plus)
        }
        assertThat(rebuilt.filterValues { it != 0L }).isEqualTo(balances.filterValues { it != 0L })
        listOf(ama, kofi, yaw).forEach {
            assertThat(balanceService.getDerivedBalance(group.id, it.id)).isEqualTo(balances.getValue(it.id))
        }
    }

    @Test
    fun `the simplified payments clear a group with shared bills and a settlement`() {
        addExpense(payer = null, ama to 334, kofi to 333, yaw to 333, payers = listOf(kofi to 700, yaw to 300))
        addExpense(payer = ama, ama to 600, yaw to 600)
        addSettlement(from = yaw, to = kofi, amount = 100, status = "CONFIRMED")

        val balances = balanceService.deriveBalances(group.id)
        val payments = DebtSimplification.simplify(balances)

        val left = balances.toMutableMap()
        payments.forEach {
            left.merge(it.payerId, it.amount, Long::plus)
            left.merge(it.recipientId, -it.amount, Long::plus)
        }
        assertThat(left.values).containsOnly(0L)
        assertThat(payments.size).isLessThanOrEqualTo(balances.values.count { it != 0L } - 1)
    }

    @Test
    fun `the single-member check agrees with the group balances`() {
        addExpense(payer = ama, ama to 334, kofi to 333, yaw to 333)
        addExpense(payer = kofi, kofi to 1250, yaw to 750)
        addSettlement(from = yaw, to = kofi, amount = 400, status = "CONFIRMED")

        val balances = balanceService.deriveBalances(group.id)

        listOf(ama, kofi, yaw).forEach {
            assertThat(balanceService.getDerivedBalance(group.id, it.id)).isEqualTo(balances.getValue(it.id))
        }
    }

    @Test
    fun `another group's expenses and settlements never count`() {
        val other = createGroup(ama, kofi)
        addExpense(payer = ama, ama to 500, kofi to 500, inGroup = other)
        addSettlement(from = kofi, to = ama, amount = 100, status = "CONFIRMED", inGroup = other)
        addExpense(payer = kofi, kofi to 50, yaw to 50)

        assertThat(balanceService.deriveBalances(group.id)).isEqualTo(mapOf(kofi.id to 50L, yaw.id to -50L))
        assertThat(balanceService.deriveRawBilateralBalances(group.id)).containsExactly(PairBalance(yaw.id, kofi.id, 50))
    }

    @Test
    fun `settlement amounts are whole minor units and must be positive`() {
        val type =
            jdbcTemplate.queryForObject(
                "SELECT data_type FROM information_schema.columns WHERE table_name = 'settlements' AND column_name = 'amount'",
                String::class.java,
            )
        assertThat(type).isEqualTo("bigint")
        assertThrows<DataIntegrityViolationException> { addSettlement(from = kofi, to = ama, amount = 0, status = "CONFIRMED") }
    }

    private fun addExpense(
        payer: TestUser?,
        vararg shares: Pair<TestUser, Long>,
        payers: List<Pair<TestUser, Long>>? = null,
        deleted: Boolean = false,
        deletedShare: Pair<TestUser, Long>? = null,
        originalCurrency: String = "USD",
        originalAmount: Long? = null,
        inGroup: Group = group,
    ): UUID {
        val total = shares.sumOf { it.second }
        val expenseId = UUID.randomUUID()
        transactionTemplate.executeWithoutResult {
            jdbcTemplate.update(
                """
                INSERT INTO expenses (id, group_id, title, amount, split_type, created_by, deleted_at,
                                      original_currency, original_amount, exchange_rate, rate_date)
                VALUES (?, ?, 'Dinner', ?, 'EXACT', ?, ${if (deleted) "now()" else "NULL"}, ?, ?, 1, CURRENT_DATE)
                """.trimIndent(),
                expenseId,
                inGroup.id,
                total,
                ama.id,
                originalCurrency,
                originalAmount ?: total,
            )
            (payers ?: listOf(payer!! to total)).forEach { (user, paid) ->
                jdbcTemplate.update(
                    "INSERT INTO expense_payers (id, expense_id, user_id, amount, original_amount) VALUES (?, ?, ?, ?, ?)",
                    UUID.randomUUID(),
                    expenseId,
                    user.id,
                    paid,
                    paid,
                )
            }
            // A deleted expense keeps its shares active, as the app does; only the expense is marked deleted
            shares.forEach { (user, amount) -> addShare(expenseId, user, amount, deleted = false) }
            deletedShare?.let { (user, amount) -> addShare(expenseId, user, amount, deleted = true) }
        }
        return expenseId
    }

    /** Puts these parts of an expense on hold, as an objection does: as much of the shares as of what was paid. */
    private fun hold(
        expenseId: UUID,
        shares: List<Pair<TestUser, Long>>,
        payers: List<Pair<TestUser, Long>>,
    ) = transactionTemplate.executeWithoutResult {
        listOf("expense_splits" to shares, "expense_payers" to payers).forEach { (table, parts) ->
            parts.forEach { (user, amount) ->
                jdbcTemplate.update("UPDATE $table SET on_hold = ? WHERE expense_id = ? AND user_id = ?", amount, expenseId, user.id)
            }
        }
    }

    private fun addShare(
        expenseId: UUID,
        user: TestUser,
        amount: Long,
        deleted: Boolean,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO expense_splits (id, expense_id, user_id, amount, target_currency, exchange_rate, original_amount, deleted_at)
            VALUES (?, ?, ?, ?, 'USD', 1, ?, ${if (deleted) "now()" else "NULL"})
            """.trimIndent(),
            UUID.randomUUID(),
            expenseId,
            user.id,
            amount,
            amount,
        )
    }

    private fun addSettlement(
        from: TestUser,
        to: TestUser,
        amount: Long,
        status: String,
        inGroup: Group = group,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO settlements (id, group_id, payer_id, recipient_id, amount, status, proof_type, proof_reference, resolved_at, dispute_reason)
            VALUES (?, ?, ?, ?, ?, ?::varchar, 'TRANSACTION_REFERENCE', 'test',
                    CASE WHEN ?::varchar = 'PENDING' THEN NULL ELSE now() END, CASE WHEN ?::varchar = 'DISPUTED' THEN 'test' END)
            """.trimIndent(),
            UUID.randomUUID(),
            inGroup.id,
            from.id,
            to.id,
            amount,
            status,
            status,
            status,
        )
    }
}
