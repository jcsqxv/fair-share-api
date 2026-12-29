package com.devspace.fairshareapi.expenses.balances.service

import jakarta.persistence.EntityManager
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * An expense in which something is on hold: [amount] of it, of which the caller paid [yourPaid] and shares [yourShare].
 * [objectors] have an open objection; there can be none, once what stays on hold is only that of people who left.
 */
data class ExpenseOnHold(
    val id: UUID,
    val title: String,
    val expenseDate: LocalDate,
    val amount: Long,
    val yourPaid: Long,
    val yourShare: Long,
    val objectors: List<UUID>,
)

/** A group's balances and pairwise debts, read from one snapshot. */
data class GroupBalances(
    val balances: Map<UUID, Long>,
    val debts: List<PairBalance>,
)

/**
 * How a person's balance in a group came about, none of it negative: what they [paid] towards expenses, their
 * [share] of them, and what they [sent] and [received] in confirmed settlements. What is on hold is in none of
 * those, but in [paidOnHold] and [shareOnHold], which don't count in the balance.
 */
data class PersonTotals(
    val paid: Long,
    val share: Long,
    val sent: Long,
    val received: Long,
    val paidOnHold: Long = 0,
    val shareOnHold: Long = 0,
) {
    val balance: Long get() = paid - share + sent - received
}

/**
 * Balances are never stored: they are derived from the group's expenses and confirmed settlements.
 * A positive balance means the person is owed money; a negative one means they owe it.
 * Amounts are minor units of the group's currency. Deleted expenses and shares, and settlements that
 * are not CONFIRMED, never count. What is on hold because of an objection doesn't count either: it is kept next to
 * each share and each payer's amount (`on_hold`, by ExpenseHoldService), and every query here subtracts it.
 */
@Service
class BalanceService(
    private val entityManager: EntityManager,
    private val jdbcTemplate: NamedParameterJdbcTemplate,
) {
    /** One member's balance; a single query, used to block leaving or removal while money is owed. */
    @Transactional(readOnly = true)
    fun getDerivedBalance(
        groupId: UUID,
        userId: UUID,
    ): Long {
        // Native SQL skips the entities' soft-delete filter, so deleted expenses and shares are excluded here
        val query =
            """
            SELECT
                COALESCE((SELECT SUM(p.amount - p.on_hold) FROM expense_payers p JOIN expenses e ON p.expense_id = e.id WHERE e.group_id = :groupId AND p.user_id = :userId AND e.deleted_at IS NULL), 0) -
                COALESCE((SELECT SUM(es.amount - es.on_hold) FROM expense_splits es JOIN expenses e ON es.expense_id = e.id WHERE e.group_id = :groupId AND es.user_id = :userId AND e.deleted_at IS NULL AND es.deleted_at IS NULL), 0) +
                COALESCE((SELECT SUM(amount) FROM settlements WHERE group_id = :groupId AND payer_id = :userId AND status = 'CONFIRMED'), 0) -
                COALESCE((SELECT SUM(amount) FROM settlements WHERE group_id = :groupId AND recipient_id = :userId AND status = 'CONFIRMED'), 0)
            AS balance
            """.trimIndent()

        val result =
            entityManager
                .createNativeQuery(query)
                .setParameter("groupId", groupId)
                .setParameter("userId", userId)
                .singleResult

        return (result as Number).toLong()
    }

    /**
     * The caller's balance in each of [groupIds], in one query whatever their number; a group
     * where the caller has nothing is left out. Counted the same way as [getDerivedBalance].
     */
    @Transactional(readOnly = true)
    fun deriveCallerBalances(
        userId: UUID,
        groupIds: Collection<UUID>,
    ): Map<UUID, Long> {
        if (groupIds.isEmpty()) return emptyMap()
        return entityManager
            .createNativeQuery(CALLER_BALANCES_SQL)
            .setParameter("userId", userId)
            .setParameter("groupIds", groupIds)
            .resultList
            .associate {
                val row = it as Array<*>
                row[0] as UUID to (row[1] as Number).toLong()
            }
    }

    /**
     * Everyone's balance in the group: every person who paid, shares an expense or took part in a
     * confirmed settlement, including former members and anyone whose balance is now zero. The balances
     * always add up to zero.
     */
    @Transactional(readOnly = true)
    fun deriveBalances(groupId: UUID): Map<UUID, Long> = deriveTotals(groupId).mapValues { it.value.balance }

    /** What makes up each of [deriveBalances]' balances, for the same people. */
    @Transactional(readOnly = true)
    fun deriveTotals(groupId: UUID): Map<UUID, PersonTotals> = deriveTotals(listOf(groupId))[groupId].orEmpty()

    /** Each group's totals by person, in one query whatever their number; a group with nothing to count is left out. */
    @Transactional(readOnly = true)
    fun deriveTotals(groupIds: Collection<UUID>): Map<UUID, Map<UUID, PersonTotals>> {
        if (groupIds.isEmpty()) return emptyMap()
        val totals = mutableMapOf<UUID, MutableMap<UUID, PersonTotals>>()
        jdbcTemplate.query(TOTALS_SQL, mapOf("groupIds" to groupIds)) { rs ->
            totals.getOrPut(rs.getObject("group_id", UUID::class.java)) { mutableMapOf() }[rs.getObject("user_id", UUID::class.java)] =
                PersonTotals(
                    paid = rs.getLong("paid"),
                    share = rs.getLong("share"),
                    sent = rs.getLong("sent"),
                    received = rs.getLong("received"),
                    paidOnHold = rs.getLong("paid_on_hold"),
                    shareOnHold = rs.getLong("share_on_hold"),
                )
        }
        return totals
    }

    /**
     * Who owes whom before simplification. Within each expense, those who paid less than their share owe
     * those who paid more, in proportion ([DebtAllocation]); with one payer, each participant owes the
     * payer their share. A confirmed settlement reduces what its payer owes its recipient. Both directions
     * between two people are netted into one debt; pairs that net to zero are left out.
     */
    @Transactional(readOnly = true)
    fun deriveRawBilateralBalances(groupId: UUID): List<PairBalance> = debts(readNets(groupId), readSettlements(groupId))

    /**
     * Balances and debts together, both from the same rows. REPEATABLE READ makes the two queries see the same
     * snapshot, so a payment confirmed between them can't count in one and not the other.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun deriveGroupBalances(groupId: UUID): GroupBalances {
        val nets = readNets(groupId)
        val settlements = readSettlements(groupId)
        return GroupBalances(balances(nets, settlements), debts(nets, settlements))
    }

    /** The same people and amounts as [deriveBalances], also those at zero. */
    private fun balances(
        nets: Collection<Map<UUID, Long>>,
        settlements: List<ConfirmedPayments>,
    ): Map<UUID, Long> {
        val balances = mutableMapOf<UUID, Long>()
        nets.forEach { expense -> expense.forEach { (userId, net) -> balances.merge(userId, net, Math::addExact) } }
        settlements.forEach {
            balances.merge(it.payerId, it.amount, Math::addExact)
            balances.merge(it.recipientId, -it.amount, Math::addExact)
        }
        return balances
    }

    private fun debts(
        nets: Collection<Map<UUID, Long>>,
        settlements: List<ConfirmedPayments>,
    ): List<PairBalance> {
        val fromExpenses = nets.flatMap { DebtAllocation.allocate(it) }
        // A settlement from A to B cancels debt A owes B, which is the same as B owing A that amount
        val fromSettlements = settlements.map { PairBalance(debtorId = it.recipientId, creditorId = it.payerId, amount = it.amount) }
        return BalanceNetting.net(fromExpenses + fromSettlements)
    }

    /** For each expense, what everyone on it paid minus their share. */
    private fun readNets(groupId: UUID): Collection<Map<UUID, Long>> {
        val netsByExpense = mutableMapOf<UUID, MutableMap<UUID, Long>>()
        jdbcTemplate.query(EXPENSE_NETS_SQL, mapOf("groupId" to groupId)) { rs ->
            netsByExpense
                .getOrPut(rs.getObject("expense_id", UUID::class.java)) { mutableMapOf() }
                .merge(rs.getObject("user_id", UUID::class.java), rs.getLong("net"), Math::addExact)
        }
        return netsByExpense.values
    }

    private fun readSettlements(groupId: UUID): List<ConfirmedPayments> =
        jdbcTemplate.query(SETTLEMENTS_SQL, mapOf("groupId" to groupId)) { rs, _ ->
            ConfirmedPayments(
                payerId = rs.getObject("payer_id", UUID::class.java),
                recipientId = rs.getObject("recipient_id", UUID::class.java),
                amount = rs.getLong("amount"),
            )
        }

    /** What the balances leave out: the group's expenses with something on hold, latest first. */
    @Transactional(readOnly = true)
    fun findOnHold(
        groupId: UUID,
        callerId: UUID,
    ): List<ExpenseOnHold> =
        jdbcTemplate.query(ON_HOLD_SQL, mapOf("groupId" to groupId, "callerId" to callerId)) { rs, _ ->
            ExpenseOnHold(
                id = rs.getObject("id", UUID::class.java),
                title = rs.getString("title"),
                expenseDate = rs.getObject("expense_date", LocalDate::class.java),
                amount = rs.getLong("amount"),
                yourPaid = rs.getLong("your_paid"),
                yourShare = rs.getLong("your_share"),
                objectors = (rs.getArray("objectors").array as Array<*>).map { it as UUID },
            )
        }

    /** All that one person has paid another in confirmed settlements. */
    private data class ConfirmedPayments(
        val payerId: UUID,
        val recipientId: UUID,
        val amount: Long,
    )

    private companion object {
        val ON_HOLD_SQL =
            """
            SELECT e.id, e.title, e.expense_date, held.amount, held.your_paid,
                   COALESCE((SELECT es.on_hold FROM expense_splits es
                             WHERE es.expense_id = e.id AND es.user_id = :callerId AND es.deleted_at IS NULL), 0) AS your_share,
                   ARRAY(SELECT o.user_id FROM expense_objections o
                         WHERE o.expense_id = e.id AND o.ended_at IS NULL ORDER BY o.created_at, o.id) AS objectors
            FROM expenses e
            JOIN (SELECT p.expense_id, SUM(p.on_hold) AS amount,
                         COALESCE(SUM(p.on_hold) FILTER (WHERE p.user_id = :callerId), 0) AS your_paid
                  FROM expense_payers p JOIN expenses pe ON pe.id = p.expense_id
                  WHERE pe.group_id = :groupId AND p.on_hold > 0
                  GROUP BY p.expense_id) held ON held.expense_id = e.id
            WHERE e.group_id = :groupId AND e.deleted_at IS NULL
            ORDER BY e.expense_date DESC, e.id DESC
            """.trimIndent()

        val TOTALS_SQL =
            """
            SELECT group_id, user_id, SUM(paid) AS paid, SUM(share) AS share, SUM(sent) AS sent, SUM(received) AS received,
                   SUM(paid_on_hold) AS paid_on_hold, SUM(share_on_hold) AS share_on_hold
            FROM (
                SELECT e.group_id, p.user_id, p.amount - p.on_hold AS paid, 0 AS share, 0 AS sent, 0 AS received,
                       p.on_hold AS paid_on_hold, 0 AS share_on_hold
                FROM expense_payers p JOIN expenses e ON e.id = p.expense_id
                WHERE e.group_id IN (:groupIds) AND e.deleted_at IS NULL
                UNION ALL
                SELECT e.group_id, es.user_id, 0, es.amount - es.on_hold, 0, 0, 0, es.on_hold
                FROM expense_splits es JOIN expenses e ON e.id = es.expense_id
                WHERE e.group_id IN (:groupIds) AND e.deleted_at IS NULL AND es.deleted_at IS NULL
                UNION ALL
                SELECT group_id, payer_id, 0, 0, amount, 0, 0, 0 FROM settlements WHERE group_id IN (:groupIds) AND status = 'CONFIRMED'
                UNION ALL
                SELECT group_id, recipient_id, 0, 0, 0, amount, 0, 0 FROM settlements WHERE group_id IN (:groupIds) AND status = 'CONFIRMED'
            ) movements
            GROUP BY group_id, user_id
            """.trimIndent()

        val CALLER_BALANCES_SQL =
            """
            SELECT group_id, SUM(delta) AS balance
            FROM (
                SELECT e.group_id, p.amount - p.on_hold AS delta
                FROM expense_payers p JOIN expenses e ON e.id = p.expense_id
                WHERE p.user_id = :userId AND e.group_id IN (:groupIds) AND e.deleted_at IS NULL
                UNION ALL
                SELECT e.group_id, es.on_hold - es.amount
                FROM expense_splits es JOIN expenses e ON e.id = es.expense_id
                WHERE es.user_id = :userId AND e.group_id IN (:groupIds) AND e.deleted_at IS NULL AND es.deleted_at IS NULL
                UNION ALL
                SELECT group_id, amount FROM settlements
                WHERE payer_id = :userId AND group_id IN (:groupIds) AND status = 'CONFIRMED'
                UNION ALL
                SELECT group_id, -amount FROM settlements
                WHERE recipient_id = :userId AND group_id IN (:groupIds) AND status = 'CONFIRMED'
            ) movements
            GROUP BY group_id
            """.trimIndent()

        // Per expense and person: what they paid minus their share
        val EXPENSE_NETS_SQL =
            """
            SELECT expense_id, user_id, SUM(net) AS net
            FROM (
                SELECT p.expense_id, p.user_id, p.amount - p.on_hold AS net
                FROM expense_payers p JOIN expenses e ON e.id = p.expense_id
                WHERE e.group_id = :groupId AND e.deleted_at IS NULL
                UNION ALL
                SELECT es.expense_id, es.user_id, es.on_hold - es.amount
                FROM expense_splits es JOIN expenses e ON e.id = es.expense_id
                WHERE e.group_id = :groupId AND e.deleted_at IS NULL AND es.deleted_at IS NULL
            ) parts
            GROUP BY expense_id, user_id
            """.trimIndent()

        val SETTLEMENTS_SQL =
            """
            SELECT payer_id, recipient_id, SUM(amount) AS amount
            FROM settlements WHERE group_id = :groupId AND status = 'CONFIRMED'
            GROUP BY payer_id, recipient_id
            """.trimIndent()
    }
}
