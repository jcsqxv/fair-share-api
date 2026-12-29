package com.devspace.fairshareapi.expenses.objections

import com.devspace.fairshareapi.groups.domain.Group
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Whatever people do, and at whatever moment, a group's balances add up to zero and every query agrees on them. */
class ObjectionBalancesIntegrationTest : ObjectionTestBase() {
    private data class Known(
        val payers: List<Pair<TestUser, Long>>,
        val shares: List<Pair<TestUser, Long>>,
        val creator: TestUser,
        val deleted: Boolean = false,
    )

    @Test
    fun `random groups stay consistent, and ending every objection gives the balances from before`() {
        val everyone = (1..6).map { createUser("Person$it") }
        var objections = 0
        var left = 0
        repeat(GROUPS) { seed ->
            val random = Random(seed)
            val people = everyone.shuffled(random).take(random.nextInt(3, 7))
            val group = newGroup(people.first(), *people.drop(1).toTypedArray())
            // In every other group nobody leaves, so the balances without objections are known exactly
            val leaving = seed % 2 == 1
            val active = people.toMutableSet()
            val expenses = mutableMapOf<UUID, Known>()
            val payments = mutableListOf<Triple<TestUser, TestUser, Long>>()

            repeat(STEPS) {
                val actor = active.random(random)
                val id = expenses.keys.randomOrNull(random)
                val known = id?.let(expenses::getValue)
                when (random.nextInt(if (leaving) 11 else 10)) {
                    0, 1 -> {
                        val new = randomExpense(active, actor, random)
                        expenses[group.add(actor, new.payers, new.shares)] = new
                    }

                    2, 3, 4 -> {
                        if (id != null && known != null && !known.deleted) {
                            val details = group.details(actor, id)
                            val answer = group.objectTo(actor, id, details.read<Int>("$.version").toLong(), "Reason $it")
                            assertThat(answer.status == 201).`as`(answer.body).isEqualTo(details.read<Boolean>("$.canObject"))
                            if (answer.status == 201) objections++
                        }
                    }

                    5 -> {
                        if (id != null && known != null && !known.deleted) act(group, actor, id, "canAccept", "accept")
                    }

                    6 -> {
                        if (id != null && known != null && !known.deleted) {
                            val new =
                                if (random.nextBoolean()) {
                                    changeOnePart(
                                        known,
                                        random,
                                    )
                                } else {
                                    randomExpense(active, known.creator, random)
                                }
                            val answer = group.edit(people.first(), id, expenseBody(new.payers, new.shares, title = "Edit $it"))
                            if (answer.status == 200) expenses[id] = new else assertThat(answer.status).isEqualTo(400)
                        }
                    }

                    7 -> {
                        if (id != null && known != null && !known.deleted) {
                            val answer = send(HttpMethod.DELETE, people.first(), "/groups/${group.id}/expenses/$id")
                            if (answer.status ==
                                204
                            ) {
                                expenses[id] = known.copy(deleted = true)
                            } else {
                                assertThat(answer.status).isEqualTo(400)
                            }
                        }
                    }

                    8 -> {
                        if (id != null && known != null && known.deleted) {
                            val answer = send(HttpMethod.POST, people.first(), "/groups/${group.id}/expenses/$id/restore")
                            if (answer.status ==
                                200
                            ) {
                                expenses[id] = known.copy(deleted = false)
                            } else {
                                assertThat(answer.status).isEqualTo(400)
                            }
                        }
                    }

                    9 -> {
                        val balances = group.balances()
                        val to = active.filter { p -> (balances[p.id] ?: 0) > 0 }.randomOrNull(random)
                        val owed = -(balances[actor.id] ?: 0)
                        if (to != null && owed > 0) {
                            val amount = minOf(owed, balances.getValue(to.id))
                            group.pay(actor, to, amount)
                            payments += Triple(actor, to, amount)
                        }
                    }

                    else -> {
                        if (actor != people.first() && group.leave(actor).status < 300) {
                            active -= actor
                            left++
                        }
                    }
                }
                group.assertConsistent(people)
            }

            active.forEach { person ->
                expenses.filterValues { !it.deleted }.keys.forEach {
                    act(
                        group,
                        person,
                        it,
                        "canAccept",
                        "accept",
                    )
                }
            }
            group.assertConsistent(people)
            if (!leaving) assertThat(group.balances()).isEqualTo(expected(expenses.values, payments))
        }
        // Otherwise this tested little
        assertThat(objections).isGreaterThan(GROUPS)
        assertThat(left).isGreaterThan(GROUPS / 5)
    }

    @Test
    fun `two changes at the same moment never leave an amount half on hold`() {
        val ama = createUser("Ama")
        val kofi = createUser("Kofi")
        val yaw = createUser("Yaw")
        val people = listOf(ama, kofi, yaw)
        val payers = listOf(ama to 600L, kofi to 300L)
        val shares = listOf(ama to 100L, kofi to 300L, yaw to 500L)
        val changed = expenseBody(payers, listOf(ama to 200L, kofi to 300L, yaw to 400L))
        repeat(ROUNDS) {
            val group = newGroup(ama, kofi, yaw)
            val path = "/groups/${group.id}/expenses"

            // The same objection twice, then two people's
            val twice = group.add(ama, payers, shares)
            assertThat(atOnce({ group.objectTo(yaw, twice) }, { group.objectTo(yaw, twice) }).map { it.status to it.replayed })
                .containsExactlyInAnyOrder(201 to false, 201 to true)
            val both = group.add(ama, payers, shares)
            atOnce({ group.objectTo(yaw, both).ok() }, { group.objectTo(kofi, both).ok() })
            assertThat(group.details(ama, both).read<Int>("$.groupAmountOnHold")).isEqualTo(900)
            group.assertConsistent(people)

            // An objection and an edit that changes their part: refused, or ended by the edit
            val edited = group.add(ama, payers, shares)
            val (objected, _) = atOnce({ group.objectTo(yaw, edited) }, { group.edit(ama, edited, changed).ok() })
            assertThat(objected.status).isIn(201, 409)
            assertThat(group.details(ama, edited).read<Int>("$.groupAmountOnHold")).isZero()

            // Ending one while the other objects, and an objection while the expense is deleted
            atOnce({ group.act(kofi, both, objectionOf(kofi, both), "accept").ok() }, { group.edit(ama, both, changed).ok() })
            group.assertConsistent(people)
            val deleted = group.add(ama, payers, shares)
            atOnce({ group.objectTo(kofi, deleted) }, { send(HttpMethod.DELETE, ama, "$path/$deleted").ok() })
            group.assertConsistent(people)

            // Leaving while the objection that lets them leave is taken back: one of the two wins
            val alone = newGroup(ama, kofi, yaw)
            val held = alone.add(ama, listOf(ama to 300L), listOf(yaw to 300L))
            alone.objectTo(yaw, held).ok()
            val objection = objectionOf(yaw, held)
            val (accepted, leaving) = atOnce({ alone.act(yaw, held, objection, "accept") }, { alone.leave(yaw) })
            assertThat(accepted.status < 300).isNotEqualTo(leaving.status < 300)
            alone.assertConsistent(people)
        }
    }

    private fun act(
        group: Group,
        person: TestUser,
        expense: UUID,
        allowed: String,
        action: String,
    ) {
        group
            .details(person, expense)
            .read<List<String>>("$.objections[?(@.$allowed == true)].id")
            .forEach { group.act(person, expense, UUID.fromString(it), action).ok() }
    }

    private fun randomExpense(
        active: Set<TestUser>,
        creator: TestUser,
        random: Random,
    ): Known {
        val total = random.nextLong(10, 2000)
        return Known(split(total, active, random), split(total, active, random), creator)
    }

    /** One person's share grows, and so does what the first payer paid. */
    private fun changeOnePart(
        known: Known,
        random: Random,
    ): Known {
        val more = random.nextLong(1, 50)
        val index = random.nextInt(known.shares.size)
        return known.copy(
            payers = known.payers.mapIndexed { i, it -> if (i == 0) it.first to it.second + more else it },
            shares = known.shares.mapIndexed { i, it -> if (i == index) it.first to it.second + more else it },
        )
    }

    private fun split(
        total: Long,
        among: Set<TestUser>,
        random: Random,
    ): List<Pair<TestUser, Long>> {
        val people = among.shuffled(random).take(random.nextInt(1, among.size + 1))
        var left = total
        return people.mapIndexed { index, person ->
            val after = people.size - index - 1
            val part = if (after == 0) left else random.nextLong(1, left - after + 1)
            left -= part
            person to part
        }
    }

    private fun expected(
        expenses: Collection<Known>,
        payments: List<Triple<TestUser, TestUser, Long>>,
    ): Map<UUID, Long> {
        val balances = mutableMapOf<UUID, Long>()
        expenses.filter { !it.deleted }.forEach { expense ->
            expense.payers.forEach { (person, amount) -> balances.merge(person.id, amount, Long::plus) }
            expense.shares.forEach { (person, amount) -> balances.merge(person.id, -amount, Long::plus) }
        }
        payments.forEach { (from, to, amount) ->
            balances.merge(from.id, amount, Long::plus)
            balances.merge(to.id, -amount, Long::plus)
        }
        return balances.filterValues { it != 0L }
    }

    private fun <T> atOnce(
        first: () -> T,
        second: () -> T,
    ): List<T> {
        val start = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        try {
            return listOf(first, second)
                .map { action ->
                    pool.submit<T> {
                        start.await(10, TimeUnit.SECONDS)
                        action()
                    }
                }.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    private companion object {
        const val GROUPS = 24
        const val STEPS = 30
        const val ROUNDS = 5
    }
}
