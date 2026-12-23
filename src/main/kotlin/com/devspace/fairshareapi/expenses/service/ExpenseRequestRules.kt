package com.devspace.fairshareapi.expenses.service

import com.devspace.fairshareapi.expenses.domain.SplitType
import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.SplitAmountMismatchException
import java.util.UUID

/**
 * The rules an expense's payers and shares must follow, in the currency it was entered in. Shared by
 * adding and editing an expense and by recurring expenses (FS-067), which are checked the same way when
 * they are set up and again each time one is created.
 */
internal object ExpenseRequestRules {
    /** [allowedIds]: active members, plus on an edit the people already on the expense. */
    fun checkPeople(
        request: ExpenseRequest,
        allowedIds: Set<UUID>,
    ) {
        val payers = request.payers
        when {
            request.eachPaidOwnShare && payers != null -> {
                throw BusinessRuleException("Send either payers or eachPaidOwnShare, not both.")
            }

            !request.eachPaidOwnShare && payers == null -> {
                throw BusinessRuleException("Say who paid: list the payers, or set eachPaidOwnShare if everyone paid their own share.")
            }

            payers != null && payers.isEmpty() -> {
                throw BusinessRuleException("At least one payer is required.")
            }
        }
        payers?.let { list ->
            if (list.map { it.userId }.toSet().size != list.size) {
                throw BusinessRuleException("A payer is listed more than once.")
            }
            list.forEach {
                if (!allowedIds.contains(it.userId)) {
                    throw BusinessRuleException("Payer '${it.userId}' is not an active member of the group.")
                }
            }
        }

        if (request.splits.isEmpty()) {
            throw BusinessRuleException("At least one participant is required.")
        }

        if (request.splits
                .map { it.userId }
                .toSet()
                .size != request.splits.size
        ) {
            throw BusinessRuleException("A participant is listed more than once.")
        }

        request.splits.forEach {
            if (!allowedIds.contains(it.userId)) {
                throw BusinessRuleException("Participant '${it.userId}' is not an active member of the group.")
            }
        }
    }

    /** Each participant's share in the currency the expense was entered in, in request order. */
    fun originalShares(request: ExpenseRequest): List<Long> =
        when (request.splitType) {
            SplitType.EQUAL -> {
                val count = request.splits.size
                if (request.amount < count) {
                    throw BusinessRuleException("Amount is too small to split equally between $count participants.")
                }
                val base = request.amount / count
                val remainder = (request.amount % count).toInt()
                List(count) { index -> if (index < remainder) base + 1 else base }
            }

            SplitType.EXACT -> {
                val shares =
                    request.splits.map {
                        val amount = it.amount ?: throw BusinessRuleException("Amount is required for exact splits.")
                        if (amount < 1) {
                            throw BusinessRuleException("Split amount must be greater than 0.")
                        }
                        amount
                    }
                val sum = shares.sum()
                if (sum != request.amount) {
                    throw SplitAmountMismatchException(
                        "Exact split amounts must sum to the total expense amount. Expected ${request.amount}, but got $sum.",
                    )
                }
                shares
            }
        }

    /** What each payer paid in the currency the expense was entered in, in request order. */
    fun originalPayments(
        request: ExpenseRequest,
        originalShares: List<Long>,
    ): List<Pair<UUID, Long>> {
        if (request.eachPaidOwnShare) {
            return request.splits.map { it.userId }.zip(originalShares)
        }
        val payers = requireNotNull(request.payers)
        if (payers.size == 1) {
            val amount = payers.single().amount
            if (amount != null && amount != request.amount) {
                throw BusinessRuleException("The payer's amount must equal the expense amount when one person paid.")
            }
            return listOf(payers.single().userId to request.amount)
        }
        val amounts =
            payers.map {
                it.amount ?: throw BusinessRuleException("An amount is required for each payer when several people paid.")
            }
        val sum = amounts.sum()
        if (sum != request.amount) {
            throw BusinessRuleException(
                "Payer amounts must add up to the expense amount. Expected ${request.amount}, but got $sum.",
            )
        }
        return payers.map { it.userId }.zip(amounts)
    }
}
