package com.devspace.fairshareapi.expenses.controller

import com.devspace.fairshareapi.expenses.dto.ExpenseDetailDTO
import com.devspace.fairshareapi.expenses.dto.ExpenseFilterRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseRequest
import com.devspace.fairshareapi.expenses.dto.ExpenseSummaryDTO
import com.devspace.fairshareapi.expenses.service.ExpenseService
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/groups/{groupId}/expenses")
class ExpenseController(
    private val expenseService: ExpenseService,
) {
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun createExpense(
        @PathVariable groupId: UUID,
        @Valid @RequestBody request: ExpenseRequest,
    ): ExpenseDetailDTO = expenseService.createExpense(groupId, request)

    @GetMapping("/{expenseId}")
    fun getExpense(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
    ): ExpenseDetailDTO = expenseService.getExpense(groupId, expenseId)

    /** Replaces the whole expense; the body is the same as for adding one. */
    @PutMapping("/{expenseId}")
    fun updateExpense(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
        @Valid @RequestBody request: ExpenseRequest,
    ): ExpenseDetailDTO = expenseService.updateExpense(groupId, expenseId, request)

    @DeleteMapping("/{expenseId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteExpense(
        @PathVariable groupId: UUID,
        @PathVariable expenseId: UUID,
    ) = expenseService.deleteExpense(groupId, expenseId)

    @GetMapping
    fun getExpenses(
        @PathVariable groupId: UUID,
        @ParameterObject @ModelAttribute filter: ExpenseFilterRequest,
        @ParameterObject
        @PageableDefault(size = 20, sort = ["expenseDate"], direction = Sort.Direction.DESC)
        pageable: Pageable,
    ): Page<ExpenseSummaryDTO> = expenseService.getExpenses(groupId, filter, pageable)
}
