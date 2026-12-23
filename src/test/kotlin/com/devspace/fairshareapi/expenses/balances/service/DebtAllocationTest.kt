package com.devspace.fairshareapi.expenses.balances.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

/** Who owes whom within one expense, when several people paid towards it (FS-066). */
class DebtAllocationTest {
    private val ama = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val kofi = UUID.fromString("00000000-0000-0000-0000-000000000002")
    private val yaw = UUID.fromString("00000000-0000-0000-0000-000000000003")
    private val esi = UUID.fromString("00000000-0000-0000-0000-000000000004")
    private val efua = UUID.fromString("00000000-0000-0000-0000-000000000005")

    @Test
    fun `everyone who paid their own share owes nothing`() {
        assertThat(DebtAllocation.allocate(mapOf(ama to 0L, kofi to 0L))).isEmpty()
    }

    @Test
    fun `with one payer, each participant owes the payer their share`() {
        // Ama paid 900 and shares 300; Kofi and Yaw share 300 each
        val debts = DebtAllocation.allocate(mapOf(ama to 600L, kofi to -300L, yaw to -300L))

        assertThat(debts).containsExactlyInAnyOrder(PairBalance(kofi, ama, 300), PairBalance(yaw, ama, 300))
    }

    @Test
    fun `someone who paid less than their share owes those who paid more, in proportion`() {
        // Dinner of 900: Ama paid 600 and Kofi 300; shares are Ama 100, Kofi 200, Yaw 600
        val debts = DebtAllocation.allocate(mapOf(ama to 500L, kofi to 100L, yaw to -600L))

        assertThat(debts).containsExactlyInAnyOrder(PairBalance(yaw, ama, 500), PairBalance(yaw, kofi, 100))
    }

    @Test
    fun `several short and several over are shared out by how much each is short and over`() {
        // Esi and Efua are owed 600 and 400; Ama, Kofi and Yaw owe 500, 300 and 200
        val debts = DebtAllocation.allocate(mapOf(esi to 600L, efua to 400L, ama to -500L, kofi to -300L, yaw to -200L))

        assertThat(debts).containsExactlyInAnyOrder(
            PairBalance(ama, esi, 300),
            PairBalance(ama, efua, 200),
            PairBalance(kofi, esi, 180),
            PairBalance(kofi, efua, 120),
            PairBalance(yaw, esi, 120),
            PairBalance(yaw, efua, 80),
        )
    }

    @Test
    fun `rounding never loses or adds a minor unit for anyone`() {
        val nets = mapOf(ama to 1L, kofi to 1L, yaw to 1L, esi to -2L, efua to -1L)

        val debts = DebtAllocation.allocate(nets)

        assertThat(rebuild(debts)).isEqualTo(nets)
        assertThat(debts).allSatisfy { assertThat(it.amount).isPositive() }
        assertThat(DebtAllocation.allocate(nets)).isEqualTo(debts)
    }

    @Test
    fun `odd amounts that don't divide evenly still add up exactly`() {
        val nets = mapOf(ama to 333L, kofi to 334L, yaw to -100L, esi to -567L)

        val debts = DebtAllocation.allocate(nets)

        assertThat(rebuild(debts)).isEqualTo(nets)
        // Each amount is within a minor unit of its exact proportional share
        debts.forEach {
            val exact = -nets.getValue(it.debtorId).toDouble() * nets.getValue(it.creditorId) / 667
            assertThat(it.amount.toDouble()).isBetween(exact - 1, exact + 1)
        }
    }

    @Test
    fun `the largest amounts don't overflow`() {
        val max = 1_000_000_000_000L
        val nets = mapOf(ama to max - 1, kofi to 1L, yaw to -(max / 2), esi to -(max / 2))

        val debts = DebtAllocation.allocate(nets)

        assertThat(rebuild(debts)).isEqualTo(nets)
    }

    @Test
    fun `an expense whose payments and shares don't balance is refused`() {
        assertThrows<IllegalArgumentException> { DebtAllocation.allocate(mapOf(ama to 500L, kofi to -400L)) }
    }

    /** Each person's net from the debts: what they're owed minus what they owe. */
    private fun rebuild(debts: List<PairBalance>): Map<UUID, Long> {
        val nets = mutableMapOf<UUID, Long>()
        debts.forEach {
            nets.merge(it.creditorId, it.amount, Long::plus)
            nets.merge(it.debtorId, -it.amount, Long::plus)
        }
        return nets
    }
}
