package com.devspace.fairshareapi.notifications.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.UUID

class NotificationTextsTest {
    private val actor = UUID.randomUUID()

    /** The message [make] builds for [actor], as people see it when the actor is called [name]. */
    private fun shown(
        name: String,
        make: (UUID) -> NotificationMessage,
    ): NotificationMessage {
        val message = make(actor)
        assertThat(message.actorId).isEqualTo(actor)
        assertThat(message.title + message.body).doesNotContain(name)
        return message.shownAs(name)
    }

    @Test
    fun `money is shown in major units with the currency's own decimals`() {
        assertThat(NotificationTexts.money(120000, "USD")).isEqualTo("USD 1,200.00")
        assertThat(NotificationTexts.money(5, "usd")).isEqualTo("USD 0.05")
        assertThat(NotificationTexts.money(1200, "JPY")).isEqualTo("JPY 1,200")
        assertThat(NotificationTexts.money(1234567, "KWD")).isEqualTo("KWD 1,234.567")
    }

    @Test
    fun `expense messages name who did it, the expense and its amount`() {
        assertThat(shown("Ama") { NotificationTexts.expenseAdded(it, "Rent", 120000, "USD", recurring = false) })
            .isEqualTo(NotificationMessage("Ama added Rent", "USD 1,200.00"))
        assertThat(shown("Ama") { NotificationTexts.expenseAdded(it, "Rent", 120000, "USD", recurring = true) })
            .isEqualTo(NotificationMessage("Rent was added", "USD 1,200.00, from a recurring expense set up by Ama"))
        assertThat(shown("Kofi") { NotificationTexts.expenseEdited(it, "Rent", 130000, "USD") })
            .isEqualTo(NotificationMessage("Kofi edited Rent", "Now USD 1,300.00"))
        assertThat(shown("Kofi") { NotificationTexts.expenseDeleted(it, "Rent", 130000, "USD") })
            .isEqualTo(NotificationMessage("Kofi deleted Rent", "It was USD 1,300.00"))
        assertThat(shown("Kofi") { NotificationTexts.expenseRestored(it, "Rent", 130000, "USD") })
            .isEqualTo(NotificationMessage("Kofi restored Rent", "It's USD 1,300.00"))
    }

    @Test
    fun `objection messages keep what people wrote out of the title`() {
        assertThat(shown("Yaw") { NotificationTexts.expenseObjected(it, "Rent", "I had moved out") })
            .isEqualTo(NotificationMessage("Yaw objected to Rent", "I had moved out"))
        assertThat(shown("Ama") { NotificationTexts.objectionAnswered(it, "Rent", "Not until May") })
            .isEqualTo(NotificationMessage("Ama answered your objection to Rent", "Not until May"))
        assertThat(shown("Yaw") { NotificationTexts.objectionAccepted(it, "Rent") })
            .isEqualTo(NotificationMessage("Yaw says Rent is right after all", "Their objection has ended."))
        assertThat(shown("Yaw") { NotificationTexts.objectionInsisted(it, "Rent") })
            .isEqualTo(NotificationMessage("Yaw says Rent still isn't right", "What they objected to stays on hold."))
        assertThat(shown("Ama") { NotificationTexts.ownObjectionEnded(it, "Rent") })
            .isEqualTo(NotificationMessage("Your objection to Rent has ended", "Ama changed the expense. Check that it's right now."))
        assertThat(shown("Ama") { NotificationTexts.objectionEnded(it, "Rent") })
            .isEqualTo(NotificationMessage("An objection to Rent has ended", "Ama changed the expense."))
    }

    @Test
    fun `settlement messages say who paid or answered, and a dispute gives its reason`() {
        assertThat(shown("Kofi") { NotificationTexts.settlementInitiated(it, 3000, "USD", reference = "MOMO-123") })
            .isEqualTo(
                NotificationMessage("Kofi says USD 30.00 is paid", "Reference: MOMO-123. Check that it arrived, then confirm it."),
            )
        assertThat(shown("Kofi") { NotificationTexts.settlementInitiated(it, 3000, "USD", reference = null) })
            .isEqualTo(
                NotificationMessage(
                    "Kofi says USD 30.00 is paid",
                    "They added a photo of the payment. Check that it arrived, then confirm it.",
                ),
            )
        assertThat(shown("Ama") { NotificationTexts.settlementConfirmed(it, 3000, "USD") })
            .isEqualTo(NotificationMessage("Ama confirmed your payment of USD 30.00"))
        assertThat(shown("Ama") { NotificationTexts.settlementDisputed(it, 3000, "USD", "Wrong amount") })
            .isEqualTo(NotificationMessage("Ama says your USD 30.00 didn't arrive", "Wrong amount"))
        assertThat(shown("Kofi") { NotificationTexts.settlementCancelled(it, 3000, "USD") })
            .isEqualTo(NotificationMessage("Kofi cancelled their payment of USD 30.00"))
    }

    @Test
    fun `member and recurring expense messages`() {
        assertThat(shown("Yaw") { NotificationTexts.memberLeft(it, "Flat 4") })
            .isEqualTo(NotificationMessage("Yaw left Flat 4"))
        assertThat(NotificationTexts.balanceReminder(-3000, "USD", "Flat 4"))
            .isEqualTo(NotificationMessage("You owe USD 30.00 in Flat 4", "Pay when you can."))
        assertThat(NotificationTexts.balanceReminder(6000, "USD", "Flat 4"))
            .isEqualTo(NotificationMessage("You're owed USD 60.00 in Flat 4", "Confirm payments in the app when they arrive."))
        assertThat(shown("Yaw") { NotificationTexts.memberJoined(it, "Flat 4") })
            .isEqualTo(NotificationMessage("Yaw joined Flat 4"))
        assertThat(shown("Ama") { NotificationTexts.groupArchived(it, "Flat 4") })
            .isEqualTo(NotificationMessage("Ama archived Flat 4", "Nothing can be added or changed until an admin reopens it."))
        assertThat(shown("Ama") { NotificationTexts.groupReactivated(it, "Flat 4") })
            .isEqualTo(NotificationMessage("Ama reopened Flat 4", "Expenses and payments can be added again."))
        assertThat(NotificationTexts.memberRemoved("Flat 4"))
            .isEqualTo(NotificationMessage("You were removed from Flat 4"))
        assertThat(NotificationTexts.recurringExpensePaused("Rent", "The group is archived."))
            .isEqualTo(NotificationMessage("Rent stopped repeating", "The group is archived."))
        assertThat(shown("Yaw") { NotificationTexts.recurringExpenseMembersLeft("Rent", listOf(it)) })
            .isEqualTo(NotificationMessage("Rent stopped repeating", "Yaw isn't in the group any more."))
        assertThat(NotificationTexts.recurringExpenseMembersLeft("Rent", listOf(actor, UUID.randomUUID())))
            .isEqualTo(NotificationMessage("Rent stopped repeating", "2 people on it aren't in the group any more."))
    }

    @Test
    fun `comments name one or two people, or count the others`() {
        val others = List(2) { UUID.randomUUID() }

        fun commented(vararg people: UUID) = NotificationTexts.commented(people.toList(), "Taxi home", "Us too?").shownAs("Kofi", "Esi")
        assertThat(commented(actor)).isEqualTo(NotificationMessage("Kofi commented on Taxi home", "Us too?"))
        assertThat(commented(actor, others[0])).isEqualTo(NotificationMessage("Kofi and Esi commented on Taxi home", "Us too?"))
        assertThat(commented(actor, others[0], others[1]))
            .isEqualTo(NotificationMessage("Kofi and 2 others commented on Taxi home", "Us too?"))
        assertThat(NotificationTexts.commented(listOf(actor), "Taxi", "I$OTHER_ACTOR$ACTOR did").body).isEqualTo("I did")
    }

    @Test
    fun `a payment is named as its reader knows it`() {
        val recipient = UUID.randomUUID()

        fun payment(reader: UUID) = NotificationTexts.paymentFor(reader, payer = actor, recipient, 90400, "GHS")
        assertThat(payment(actor)).isEqualTo("your payment of GHS 904.00")
        assertThat(payment(recipient)).isEqualTo("the payment of GHS 904.00 to you")
        assertThat(payment(UUID.randomUUID())).isEqualTo("a payment of GHS 904.00")
    }

    @Test
    fun `a name is filled in when shown, or Someone when the person can't be found`() {
        val message = NotificationTexts.expenseAdded(actor, "Rent", 120000, "USD", recurring = true)

        assertThat(message.shownAs("Kofi").body).isEqualTo("USD 1,200.00, from a recurring expense set up by Kofi")
        assertThat(message.shownAs(null).body).isEqualTo("USD 1,200.00, from a recurring expense set up by Someone")
    }

    @Test
    fun `what people typed can't stand in for the name`() {
        val message = NotificationTexts.settlementDisputed(actor, 3000, "USD", "Ask $ACTOR why")

        assertThat(message.shownAs("Ama")).isEqualTo(NotificationMessage("Ama says your USD 30.00 didn't arrive", "Ask  why"))
        assertThat(NotificationTexts.memberRemoved("Flat $ACTOR").title).isEqualTo("You were removed from Flat ")
    }

    @Test
    fun `a message is shortened to fit after the name is filled in`() {
        val shown = NotificationTexts.expenseAdded(actor, "r".repeat(250), 100, "USD", recurring = false).shownAs("Kofi Mensah")

        assertThat(shown.title).hasSize(255).startsWith("Kofi Mensah added rrr").endsWith("…")
    }

    @Test
    fun `a message fits the notification's columns`() {
        val long = NotificationMessage("t".repeat(300), "b".repeat(600)).fitted()

        assertThat(long.title).hasSize(255).endsWith("…")
        assertThat(long.body).hasSize(500).endsWith("…")
        assertThat(NotificationMessage("Short").fitted()).isEqualTo(NotificationMessage("Short"))
    }
}
