package com.devspace.fairshareapi.expenses.balances.controller

import com.devspace.fairshareapi.expenses.balances.dto.BalanceSummaryDTO
import com.devspace.fairshareapi.expenses.balances.dto.BalanceTotalsDTO
import com.devspace.fairshareapi.expenses.balances.dto.BilateralBalanceDTO
import com.devspace.fairshareapi.expenses.balances.service.GroupBalanceService
import io.swagger.v3.oas.annotations.Operation
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/groups/{groupId}/balances")
class BalanceController(
    private val groupBalanceService: GroupBalanceService,
) {
    /** The caller's totals, who owes whom, and a short list of payments that would clear the group. */
    @GetMapping
    fun getBalances(
        @PathVariable groupId: UUID,
    ): BalanceSummaryDTO = groupBalanceService.getSummary(groupId)

    @Operation(
        description =
            "How each member's balance came about: what they paid, their share, and what was paid back. " +
                "For any active member of the group.",
    )
    @GetMapping("/totals")
    fun getTotals(
        @PathVariable groupId: UUID,
    ): BalanceTotalsDTO = groupBalanceService.getTotals(groupId)

    /** Positive: the caller owes [userId]. Negative: [userId] owes the caller. Former members can be asked about. */
    @GetMapping("/{userId}")
    fun getBalanceWith(
        @PathVariable groupId: UUID,
        @PathVariable userId: UUID,
    ): BilateralBalanceDTO = groupBalanceService.getBalanceWith(groupId, userId)
}
