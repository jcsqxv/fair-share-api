package com.devspace.fairshareapi.expenses.objections

import com.devspace.fairshareapi.expenses.objections.service.HeldAmounts
import com.devspace.fairshareapi.expenses.objections.service.HeldPart
import com.devspace.fairshareapi.expenses.objections.service.OnHold
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.random.Random

/** What is on hold in one expense, for any payers, shares, objections and people who left. */
class HeldAmountsTest {
    private val people = (1..6).map { UUID(0, it.toLong()) }
    private val ama = people[0]
    private val kofi = people[1]
    private val yaw = people[2]
    private val esi = people[3]

    @Test
    fun `a share on hold is taken from the payers in proportion to what they paid`() {
        val onHold = workOut(listOf(ama to 600, kofi to 300), listOf(ama to 300, yaw to 400, esi to 200), objectors = setOf(yaw))

        assertThat(onHold.shares).isEqualTo(mapOf(ama to 0L, yaw to 400L, esi to 0L))
        // 266.67 and 133.33
        assertThat(onHold.paid).isEqualTo(mapOf(ama to 267L, kofi to 133L))
    }

    @Test
    fun `an objection by a payer holds everything, whatever else is on hold`() {
        val onHold = workOut(listOf(ama to 600, kofi to 300), listOf(yaw to 500, esi to 400), objectors = setOf(kofi, yaw))

        assertThat(onHold.paid).isEqualTo(mapOf(ama to 600L, kofi to 300L))
        assertThat(onHold.shares).isEqualTo(mapOf(yaw to 500L, esi to 400L))
    }

    @Test
    fun `the largest amounts don't overflow`() {
        val most = 1_000_000_000_000L
        val onHold = workOut(listOf(ama to most - 1, kofi to 1), listOf(yaw to most - 1, esi to 1), objectors = setOf(yaw))

        assertThat(onHold.paid.values.sum()).isEqualTo(most - 1)
        assertThat(onHold.paid.getValue(kofi)).isBetween(0, 1)
    }

    @Test
    fun `what someone who left had on hold stays, with as much on the other side`() {
        // Kofi objected as a payer, so all of it was on hold; then Yaw left, and Kofi says it is right
        val sharerLeft =
            HeldAmounts.workOut(
                listOf(HeldPart(ama, 600, 600), HeldPart(kofi, 300, 300)),
                listOf(HeldPart(yaw, 500, 500), HeldPart(esi, 400, 400)),
                objectors = emptySet(),
                gone = setOf(yaw),
            )
        assertThat(sharerLeft.shares).isEqualTo(mapOf(yaw to 500L, esi to 0L))
        assertThat(sharerLeft.paid).isEqualTo(mapOf(ama to 333L, kofi to 167L))

        val payerLeft =
            HeldAmounts.workOut(
                listOf(HeldPart(ama, 600, 600), HeldPart(kofi, 300, 300)),
                listOf(HeldPart(yaw, 500, 500), HeldPart(esi, 400, 400)),
                objectors = emptySet(),
                gone = setOf(ama),
            )
        assertThat(payerLeft.paid).isEqualTo(mapOf(ama to 600L, kofi to 0L))
        assertThat(payerLeft.shares.values.sum()).isEqualTo(600)
    }

    @Test
    fun `an expense only someone who left paid can't be put on hold without changing their balance`() {
        val paid = listOf(HeldPart(ama, 900, 0))
        val shares = listOf(HeldPart(yaw, 500, 0), HeldPart(esi, 400, 0))

        val onHold = HeldAmounts.workOut(paid, shares, setOf(yaw), gone = setOf(ama))

        assertThat(HeldAmounts.affected(setOf(ama), paid, shares, onHold)).containsExactly(ama)
    }

    @Test
    fun `whatever happens, both sides hold the same and nobody more than they have`() {
        val random = Random(1)
        repeat(20_000) {
            val total = random.nextLong(6, if (random.nextBoolean()) 50 else 1_000_000_000_000)
            var paid = split(total, people.shuffled(random).take(random.nextInt(1, 6)), random)
            var shares = split(total, people.shuffled(random).take(random.nextInt(1, 6)), random)
            val objectors = mutableSetOf<UUID>()
            val gone = mutableSetOf<UUID>()

            repeat(8) {
                val person = people.random(random)
                val inIt = paid.any { it.userId == person } || shares.any { it.userId == person }
                val leaves = random.nextInt(4) == 0
                val starts = person !in objectors
                if (leaves) {
                    gone += person
                } else if (person !in gone && inIt) {
                    val now = if (starts) objectors + person else objectors - person
                    val after = HeldAmounts.workOut(paid, shares, now, gone)
                    val affected = HeldAmounts.affected(gone, paid, shares, after)
                    // Only starting an objection may be impossible; it is then refused
                    if (!starts) assertThat(affected).isEmpty()
                    if (affected.isEmpty()) {
                        if (starts) objectors += person else objectors -= person
                        paid = paid.map { it.copy(onHold = after.paid.getValue(it.userId)) }
                        shares = shares.map { it.copy(onHold = after.shares.getValue(it.userId)) }
                        check(paid, shares, objectors, gone)
                    }
                }
            }
            if (gone.isEmpty()) {
                val none = HeldAmounts.workOut(paid, shares, emptySet(), gone)
                assertThat(none.paid.values + none.shares.values).containsOnly(0L)
            }
        }
    }

    private fun check(
        paid: List<HeldPart>,
        shares: List<HeldPart>,
        objectors: Set<UUID>,
        gone: Set<UUID>,
    ) {
        assertThat(paid.sumOf { it.onHold }).isEqualTo(shares.sumOf { it.onHold })
        (paid + shares).forEach { assertThat(it.onHold).isBetween(0, it.amount) }
        shares.filter { it.userId in objectors }.forEach { assertThat(it.onHold).isEqualTo(it.amount) }
        if (paid.any { it.userId in objectors }) assertThat(paid + shares).allMatch { it.onHold == it.amount }
        if (gone.isEmpty() && paid.none { it.userId in objectors }) {
            assertThat(shares.filter { it.userId !in objectors }).allMatch { it.onHold == 0L }
        }
    }

    private fun workOut(
        paid: List<Pair<UUID, Long>>,
        shares: List<Pair<UUID, Long>>,
        objectors: Set<UUID>,
    ): OnHold = HeldAmounts.workOut(paid.parts(), shares.parts(), objectors, gone = emptySet())

    private fun List<Pair<UUID, Long>>.parts() = map { HeldPart(it.first, it.second, 0) }

    private fun split(
        total: Long,
        among: List<UUID>,
        random: Random,
    ): List<HeldPart> {
        var left = total
        return among.mapIndexed { index, id ->
            val after = among.size - index - 1
            val part = if (after == 0) left else random.nextLong(1, left - after + 1)
            left -= part
            HeldPart(id, part, 0)
        }
    }
}
