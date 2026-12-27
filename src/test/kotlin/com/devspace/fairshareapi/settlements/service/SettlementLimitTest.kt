package com.devspace.fairshareapi.settlements.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SettlementLimitTest {
    @Test
    fun `the limit is the smaller of what the payer owes and what the recipient is owed`() {
        assertThat(limit(payerBalance = -500, recipientBalance = 300)).isEqualTo(300)
        assertThat(limit(payerBalance = -200, recipientBalance = 300)).isEqualTo(200)
    }

    @Test
    fun `payments that are still pending are taken off`() {
        assertThat(limit(payerBalance = -500, recipientBalance = 500, pendingFromPayer = 100, pendingToRecipient = 300)).isEqualTo(200)
        assertThat(limit(payerBalance = -500, recipientBalance = 500, pendingFromPayer = 600)).isZero()
    }

    @Test
    fun `there is nothing to pay unless one owes and the other is owed`() {
        assertThat(limit(payerBalance = 100, recipientBalance = 300)).isZero()
        assertThat(limit(payerBalance = -100, recipientBalance = -300)).isZero()
        assertThat(limit(payerBalance = 0, recipientBalance = 0)).isZero()
    }

    private fun limit(
        payerBalance: Long,
        recipientBalance: Long,
        pendingFromPayer: Long = 0,
        pendingToRecipient: Long = 0,
    ) = SettlementLimit.of(payerBalance, recipientBalance, pendingFromPayer, pendingToRecipient)
}
