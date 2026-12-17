package com.devspace.fairshareapi.shared

import com.devspace.fairshareapi.shared.exception.InvalidSortException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort

class PageableSanitizerTest {
    private val allowed = mapOf("expenseDate" to "expense_date", "amount" to "amount")

    @Test
    fun `maps allowed properties to columns and adds the tiebreaker`() {
        val result = PageableSanitizer.sanitize(PageRequest.of(0, 20, Sort.by(Sort.Order.asc("expenseDate"))), allowed)

        assertThat(result.sort.toList())
            .containsExactly(Sort.Order.asc("expense_date"), Sort.Order.desc("created_at"))
    }

    @Test
    fun `rejects a property that is not in the allow-list`() {
        val ex =
            assertThrows<InvalidSortException> {
                PageableSanitizer.sanitize(PageRequest.of(0, 20, Sort.by("expense_date")), allowed)
            }

        assertThat(ex.code).isEqualTo("INVALID_SORT")
        assertThat(ex.message).doesNotContain("expense_date")
    }

    @Test
    fun `caps the page size`() {
        assertThat(PageableSanitizer.sanitize(PageRequest.of(0, 500), allowed).pageSize).isEqualTo(100)
    }
}
