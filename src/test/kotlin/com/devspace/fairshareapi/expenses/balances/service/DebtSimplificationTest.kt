package com.devspace.fairshareapi.expenses.balances.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID
import kotlin.random.Random

/** The fewest payments the greedy method finds that clear everyone's balance (FS-030). */
class DebtSimplificationTest {
    private val ama = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val kofi = UUID.fromString("00000000-0000-0000-0000-000000000002")
    private val yaw = UUID.fromString("00000000-0000-0000-0000-000000000003")
    private val esi = UUID.fromString("00000000-0000-0000-0000-000000000004")
    private val efua = UUID.fromString("00000000-0000-0000-0000-000000000005")

    @Test
    fun `nobody owing anything needs no payments`() {
        assertThat(DebtSimplification.simplify(emptyMap())).isEmpty()
        assertThat(DebtSimplification.simplify(mapOf(ama to 0L, kofi to 0L))).isEmpty()
    }

    @Test
    fun `one person owing another pays them`() {
        assertThat(DebtSimplification.simplify(mapOf(ama to 500L, kofi to -500L)))
            .containsExactly(SimplifiedPayment(kofi, ama, 500))
    }

    @Test
    fun `a chain of debts becomes one payment`() {
        // Ama owes Kofi 300 and Kofi owes Yaw 300: Kofi is left at zero
        assertThat(DebtSimplification.simplify(mapOf(ama to -300L, kofi to 0L, yaw to 300L)))
            .containsExactly(SimplifiedPayment(ama, yaw, 300))
    }

    @Test
    fun `several people owing one person each pay them`() {
        val payments = DebtSimplification.simplify(mapOf(ama to 900L, kofi to -300L, yaw to -400L, esi to -200L))

        assertThat(payments).containsExactlyInAnyOrder(
            SimplifiedPayment(kofi, ama, 300),
            SimplifiedPayment(yaw, ama, 400),
            SimplifiedPayment(esi, ama, 200),
        )
    }

    @Test
    fun `one person owing several pays each of them`() {
        val payments = DebtSimplification.simplify(mapOf(ama to -900L, kofi to 300L, yaw to 600L))

        assertThat(payments).containsExactlyInAnyOrder(SimplifiedPayment(ama, yaw, 600), SimplifiedPayment(ama, kofi, 300))
    }

    @Test
    fun `a mixed group is cleared with at most one payment fewer than the people involved`() {
        val balances = mapOf(ama to 700L, kofi to -250L, yaw to -650L, esi to 200L)

        val payments = DebtSimplification.simplify(balances)

        assertClears(balances, payments)
        assertThat(payments.size).isLessThanOrEqualTo(3)
    }

    @Test
    fun `someone owing exactly what another is owed pays them directly`() {
        val balances = mapOf(ama to -300L, kofi to -500L, yaw to 300L, esi to 500L)

        assertThat(DebtSimplification.simplify(balances))
            .containsExactlyInAnyOrder(SimplifiedPayment(ama, yaw, 300), SimplifiedPayment(kofi, esi, 500))
    }

    @Test
    fun `exact matches save a payment that pairing largest first would need`() {
        // Largest first: Ama 600 to Yaw 400, Kofi 400 to Esi 300, Ama 200 to Efua 300, Kofi 100 to Efua: four.
        // Kofi owes exactly what Yaw is owed, so pairing them first leaves Ama to pay Esi and Efua: three.
        val balances = mapOf(ama to -600L, kofi to -400L, yaw to 400L, esi to 300L, efua to 300L)

        val payments = DebtSimplification.simplify(balances)

        assertClears(balances, payments)
        assertThat(payments).hasSize(3).contains(SimplifiedPayment(kofi, yaw, 400))
    }

    @Test
    fun `the same balances always give the same payments, in the same order`() {
        val balances = mapOf(ama to 400L, kofi to 400L, yaw to -400L, esi to -400L)

        val first = DebtSimplification.simplify(balances)

        assertThat(DebtSimplification.simplify(balances.entries.reversed().associate { it.toPair() })).isEqualTo(first)
        assertThat(DebtSimplification.simplify(LinkedHashMap(balances))).isEqualTo(first)
    }

    @Test
    fun `the largest amounts don't overflow`() {
        val max = 1_000_000_000_000L * 1_000
        val balances = mapOf(ama to max, kofi to max, yaw to -max, esi to -max)

        assertClears(balances, DebtSimplification.simplify(balances))
    }

    @Test
    fun `balances that don't add up to zero are refused`() {
        assertThrows<IllegalArgumentException> { DebtSimplification.simplify(mapOf(ama to 500L, kofi to -400L)) }
    }

    @Test
    fun `random groups are always cleared exactly, with at most one payment fewer than the people involved`() {
        val random = Random(30)
        repeat(1_000) {
            val people = List(random.nextInt(1, 12)) { UUID(0, it.toLong() + 1) }
            val balances = people.dropLast(1).associateWith { random.nextLong(-50_000, 50_000) }.toMutableMap()
            balances[people.last()] = -balances.values.sum()

            val payments = DebtSimplification.simplify(balances)

            assertClears(balances, payments)
            val involved = balances.values.count { it != 0L }
            assertThat(payments.size).isLessThanOrEqualTo(maxOf(involved - 1, 0))
        }
    }

    /** Every payment is positive, between two different people, and together they bring everyone to zero. */
    private fun assertClears(
        balances: Map<UUID, Long>,
        payments: List<SimplifiedPayment>,
    ) {
        val left = balances.toMutableMap()
        payments.forEach {
            assertThat(it.amount).isPositive()
            assertThat(it.payerId).isNotEqualTo(it.recipientId)
            left.merge(it.payerId, it.amount, Long::plus)
            left.merge(it.recipientId, -it.amount, Long::plus)
        }
        assertThat(left.values).allMatch { it == 0L }
        assertThat(payments.sumOf { it.amount }).isEqualTo(balances.values.filter { it > 0 }.sum())
    }
}
