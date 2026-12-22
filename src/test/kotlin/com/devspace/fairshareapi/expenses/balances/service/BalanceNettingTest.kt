package com.devspace.fairshareapi.expenses.balances.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.UUID

/** Netting what each person owes another into one debt per pair (FS-029). */
class BalanceNettingTest {
    private val ama = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val kofi = UUID.fromString("00000000-0000-0000-0000-000000000002")
    private val yaw = UUID.fromString("00000000-0000-0000-0000-000000000003")

    @Test
    fun `nothing owed gives no debts`() {
        assertThat(BalanceNetting.net(emptyList())).isEmpty()
    }

    @Test
    fun `amounts owed the same way add up`() {
        val debts = BalanceNetting.net(listOf(PairBalance(kofi, ama, 300), PairBalance(kofi, ama, 200)))

        assertThat(debts).containsExactly(PairBalance(kofi, ama, 500))
    }

    @Test
    fun `opposite debts cancel, leaving the difference owed by whoever owes more`() {
        val debts = BalanceNetting.net(listOf(PairBalance(kofi, ama, 500), PairBalance(ama, kofi, 800)))

        assertThat(debts).containsExactly(PairBalance(ama, kofi, 300))
    }

    @Test
    fun `a pair that cancels exactly is left out`() {
        val debts = BalanceNetting.net(listOf(PairBalance(kofi, ama, 500), PairBalance(ama, kofi, 500)))

        assertThat(debts).isEmpty()
    }

    @Test
    fun `each pair is netted on its own, in a stable order`() {
        val input =
            listOf(
                PairBalance(yaw, kofi, 100),
                PairBalance(kofi, ama, 400),
                PairBalance(yaw, ama, 250),
                PairBalance(ama, kofi, 150),
            )

        val debts = BalanceNetting.net(input)

        assertThat(debts).containsExactly(
            PairBalance(kofi, ama, 250),
            PairBalance(yaw, ama, 250),
            PairBalance(yaw, kofi, 100),
        )
        assertThat(BalanceNetting.net(input.reversed())).isEqualTo(debts)
    }

    @Test
    fun `someone can't owe themselves`() {
        assertThat(BalanceNetting.net(listOf(PairBalance(ama, ama, 500)))).isEmpty()
    }
}
