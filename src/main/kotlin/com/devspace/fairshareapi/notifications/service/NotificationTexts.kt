package com.devspace.fairshareapi.notifications.service

import java.math.BigDecimal
import java.util.Currency
import java.util.Locale
import java.util.UUID

/**
 * Stands for the person a notification names, in its stored text. It is filled in with their name as
 * it is when the notification is shown or the email sent, so a renamed or deleted person is never shown
 * by an old name. A private-use character, removed from anything people typed.
 */
const val ACTOR = "\uE000"

/** Stands for the second person, in the few texts that name two. */
const val OTHER_ACTOR = "\uE001"

/** Shown when the person a notification names can't be found. */
const val UNKNOWN_ACTOR = "Someone"

/**
 * What a notification says: a short [title], and a [body] with the detail, if any. [actorId] is the
 * person whose name goes where the text holds [ACTOR], and [otherActorId] the one for [OTHER_ACTOR].
 */
data class NotificationMessage(
    val title: String,
    val body: String? = null,
    val actorId: UUID? = null,
    val otherActorId: UUID? = null,
) {
    /** Shortened, if need be, to the notification's columns. */
    fun fitted(): NotificationMessage = copy(title = title.fit(MAX_TITLE_LENGTH), body = body?.fit(MAX_BODY_LENGTH))

    /** As people see it: the names (or [UNKNOWN_ACTOR] when null) in place of [ACTOR] and [OTHER_ACTOR], shortened again to fit. */
    fun shownAs(
        actorName: String?,
        otherActorName: String? = null,
    ): NotificationMessage {
        fun String.named() = replace(ACTOR, actorName ?: UNKNOWN_ACTOR).replace(OTHER_ACTOR, otherActorName ?: UNKNOWN_ACTOR)
        return NotificationMessage(title.named(), body?.named()).fitted()
    }

    private fun String.fit(max: Int): String = if (length <= max) this else take(max - 1) + "…"

    private companion object {
        const val MAX_TITLE_LENGTH = 255
        const val MAX_BODY_LENGTH = 500
    }
}

/**
 * The text of each notification. Amounts are in minor units of [currency]. A person named is given by
 * id and left as [ACTOR]; anything people typed has [ACTOR] and [OTHER_ACTOR] removed, so it can't stand in for a name.
 */
object NotificationTexts {
    fun expenseAdded(
        actor: UUID,
        title: String,
        amount: Long,
        currency: String,
        recurring: Boolean,
    ): NotificationMessage =
        if (recurring) {
            NotificationMessage(
                "${title.typed()} was added",
                "${money(amount, currency)}, from a recurring expense set up by $ACTOR",
                actor,
            )
        } else {
            NotificationMessage("$ACTOR added ${title.typed()}", money(amount, currency), actor)
        }

    fun expenseEdited(
        actor: UUID,
        title: String,
        amount: Long,
        currency: String,
    ) = NotificationMessage("$ACTOR edited ${title.typed()}", "Now ${money(amount, currency)}", actor)

    fun expenseDeleted(
        actor: UUID,
        title: String,
        amount: Long,
        currency: String,
    ) = NotificationMessage("$ACTOR deleted ${title.typed()}", "It was ${money(amount, currency)}", actor)

    fun expenseRestored(
        actor: UUID,
        title: String,
        amount: Long,
        currency: String,
    ) = NotificationMessage("$ACTOR restored ${title.typed()}", "It's ${money(amount, currency)}", actor)

    // What people wrote goes in the body only: the title is an email's subject
    fun expenseObjected(
        person: UUID,
        title: String,
        reason: String,
    ) = NotificationMessage("$ACTOR objected to ${title.typed()}", reason.typed(), person)

    fun objectionAnswered(
        actor: UUID,
        title: String,
        answer: String,
    ) = NotificationMessage("$ACTOR answered your objection to ${title.typed()}", answer.typed(), actor)

    fun objectionInsisted(
        person: UUID,
        title: String,
    ) = NotificationMessage("$ACTOR says ${title.typed()} still isn't right", "What they objected to stays on hold.", person)

    fun objectionAccepted(
        person: UUID,
        title: String,
    ) = NotificationMessage("$ACTOR says ${title.typed()} is right after all", "Their objection has ended.", person)

    /** To whoever objected; [editor] changed the expense for them. */
    fun ownObjectionEnded(
        editor: UUID,
        title: String,
    ) = NotificationMessage(
        "Your objection to ${title.typed()} has ended",
        "$ACTOR changed the expense. Check that it's right now.",
        editor,
    )

    /** To whoever added the expense and its payers. */
    fun objectionEnded(
        editor: UUID,
        title: String,
    ) = NotificationMessage("An objection to ${title.typed()} has ended", "$ACTOR changed the expense.", editor)

    /** [people] who commented, the latest first and each once, on an expense or a payment, with the newest [text]. */
    fun commented(
        people: List<UUID>,
        on: String,
        text: String,
    ): NotificationMessage {
        val who =
            when (people.size) {
                1 -> ACTOR
                2 -> "$ACTOR and $OTHER_ACTOR"
                else -> "$ACTOR and ${people.size - 1} others"
            }
        val other = if (people.size == 2) people[1] else null
        return NotificationMessage("$who commented on ${on.typed()}", text.typed(), people.first(), other)
    }

    /** A payment, as the person who reads about it knows it. */
    fun paymentFor(
        reader: UUID,
        payer: UUID,
        recipient: UUID,
        amount: Long,
        currency: String,
    ): String =
        when (reader) {
            payer -> "your payment of ${money(amount, currency)}"
            recipient -> "the payment of ${money(amount, currency)} to you"
            else -> "a payment of ${money(amount, currency)}"
        }

    /** With the proof: the transaction [reference], or a photo when there is none. */
    fun settlementInitiated(
        payer: UUID,
        amount: Long,
        currency: String,
        reference: String?,
    ) = NotificationMessage("$ACTOR says ${money(amount, currency)} is paid", checkProof(reference), payer)

    /** New proof for a payment the recipient had disputed. */
    fun settlementProofSent(
        payer: UUID,
        amount: Long,
        currency: String,
        reference: String?,
    ) = NotificationMessage("$ACTOR sent new proof that ${money(amount, currency)} is paid", checkProof(reference), payer)

    private fun checkProof(reference: String?): String {
        val proof = reference?.let { "Reference: ${it.typed()}." } ?: "They added a photo of the payment."
        return "$proof Check that it arrived, then confirm it."
    }

    fun settlementConfirmed(
        recipient: UUID,
        amount: Long,
        currency: String,
    ) = NotificationMessage("$ACTOR confirmed your payment of ${money(amount, currency)}", actorId = recipient)

    fun settlementDisputed(
        recipient: UUID,
        amount: Long,
        currency: String,
        reason: String,
    ) = NotificationMessage("$ACTOR says your ${money(amount, currency)} didn't arrive", reason.typed(), recipient)

    fun settlementCancelled(
        payer: UUID,
        amount: Long,
        currency: String,
    ) = NotificationMessage("$ACTOR cancelled their payment of ${money(amount, currency)}", actorId = payer)

    fun memberLeft(
        member: UUID,
        group: String,
    ) = NotificationMessage("$ACTOR left ${group.typed()}", actorId = member)

    /** A negative [balance] is owed by the person, a positive one to them. */
    fun balanceReminder(
        balance: Long,
        currency: String,
        group: String,
    ) = if (balance < 0) {
        NotificationMessage("You owe ${money(-balance, currency)} in ${group.typed()}", "Pay when you can.")
    } else {
        NotificationMessage("You're owed ${money(balance, currency)} in ${group.typed()}", "Confirm payments in the app when they arrive.")
    }

    fun memberJoined(
        member: UUID,
        group: String,
    ) = NotificationMessage("$ACTOR joined ${group.typed()}", actorId = member)

    fun groupArchived(
        admin: UUID,
        group: String,
    ) = NotificationMessage("$ACTOR archived ${group.typed()}", "Nothing can be added or changed until an admin reopens it.", admin)

    fun groupReactivated(
        admin: UUID,
        group: String,
    ) = NotificationMessage("$ACTOR reopened ${group.typed()}", "Expenses and payments can be added again.", admin)

    fun joinRequested(
        person: UUID,
        group: String,
    ) = NotificationMessage("$ACTOR asked to join ${group.typed()}", "Approve or reject the request.", person)

    fun joinApproved(group: String) = NotificationMessage("Your request to join ${group.typed()} was approved", "You're now a member.")

    fun joinRejected(group: String) = NotificationMessage("Your request to join ${group.typed()} was declined")

    fun memberRemoved(group: String) = NotificationMessage("You were removed from ${group.typed()}")

    fun recurringExpensePaused(
        title: String,
        reason: String,
    ) = NotificationMessage("${title.typed()} stopped repeating", reason.typed())

    /** A recurring expense stopped because the [people] on it left the group: one is named, several counted. */
    fun recurringExpenseMembersLeft(
        title: String,
        people: List<UUID>,
    ) = if (people.size == 1) {
        NotificationMessage("${title.typed()} stopped repeating", "$ACTOR isn't in the group any more.", people.single())
    } else {
        NotificationMessage("${title.typed()} stopped repeating", "${people.size} people on it aren't in the group any more.")
    }

    /** Emailed to the person themself. [change] is one of the three below; more are added on lines of their own. */
    fun paymentDetailsChanged(change: String) = NotificationMessage("Your payment details changed", change)

    // Only the service or bank: never a number or a name on an account
    fun paymentDetailAdded(service: String) = "${service.typed()} was added."

    fun paymentDetailChanged(
        before: String,
        after: String,
    ) = if (before == after) "${after.typed()} was changed." else "${before.typed()} was changed to ${after.typed()}."

    fun paymentDetailRemoved(service: String) = "${service.typed()} was removed."

    const val MORE_CHANGES = "There were more changes after that."

    /** Sent to the old address, so it doesn't say what the new one is. */
    fun emailChanged() =
        NotificationMessage("Your FairShare email was changed", "You no longer sign in to FairShare with this address, but with a new one.")

    /** What someone typed, unable to stand in for a name. */

    private fun String.typed(): String = replace(ACTOR, "").replace(OTHER_ACTOR, "")

    /** [amount] minor units shown in major units, such as "USD 1,200.00", with the currency's own decimals. */
    fun money(
        amount: Long,
        currency: String,
    ): String {
        val code = currency.uppercase(Locale.ROOT)
        val digits = runCatching { Currency.getInstance(code).defaultFractionDigits }.getOrNull()?.takeIf { it >= 0 } ?: 2
        return "%s %,.${digits}f".format(Locale.ROOT, code, BigDecimal.valueOf(amount, digits))
    }
}
