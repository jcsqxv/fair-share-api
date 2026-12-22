package com.devspace.fairshareapi.expenses.balances.service

import jakarta.persistence.EntityManager
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Service
class BalanceService(
    private val entityManager: EntityManager,
) {
    @Transactional(readOnly = true)
    fun getDerivedBalance(
        groupId: UUID,
        userId: UUID,
    ): Long {
        // Native SQL skips the entities' soft-delete filter, so deleted expenses and shares are excluded here
        val query =
            """
            SELECT
                COALESCE((SELECT SUM(amount) FROM expenses WHERE group_id = :groupId AND payer_id = :userId AND deleted_at IS NULL), 0) -
                COALESCE((SELECT SUM(es.amount) FROM expense_splits es JOIN expenses e ON es.expense_id = e.id WHERE e.group_id = :groupId AND es.user_id = :userId AND e.deleted_at IS NULL AND es.deleted_at IS NULL), 0) +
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
}
