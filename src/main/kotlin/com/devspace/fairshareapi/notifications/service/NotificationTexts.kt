package com.devspace.fairshareapi.notifications.service

import java.math.BigDecimal
import java.util.Currency
import java.util.Locale

/** What a notification says: a short [title], and a [body] with the detail, if any. */
data class NotificationMessage(
    val title: String,
    val body: String? = null,
) {
    /** Shortened, if need be, to the notification's columns. */
    fun fitted(): NotificationMessage = NotificationMessage(title.fit(MAX_TITLE_LENGTH), body?.fit(MAX_BODY_LENGTH))

    private fun String.fit(max: Int): String = if (length <= max) this else take(max - 1) + "…"

    private companion object {
        const val MAX_TITLE_LENGTH = 255
        const val MAX_BODY_LENGTH = 500
    }
}

/** The text of each notification (FS-039). Amounts are in minor units of [currency]. */
object NotificationTexts {
    fun expenseAdded(
        actor: String,
        title: String,
        amount: Long,
        currency: String,
        recurring: Boolean,
    ): NotificationMessage =
        if (recurring) {
            NotificationMessage("$title was added", "${money(amount, currency)}, from a recurring expense set up by $actor")
        } else {
            NotificationMessage("$actor added $title", money(amount, currency))
        }

    fun expenseEdited(
        actor: String,
        title: String,
        amount: Long,
        currency: String,
    ) = NotificationMessage("$actor edited $title", "Now ${money(amount, currency)}")

    fun expenseDeleted(
        actor: String,
        title: String,
        amount: Long,
        currency: String,
    ) = NotificationMessage("$actor deleted $title", "It was ${money(amount, currency)}")

    /** With the proof: the transaction [reference], or a photo when there is none. */
    fun settlementInitiated(
        payer: String,
        amount: Long,
        currency: String,
        reference: String?,
    ): NotificationMessage {
        val proof = reference?.let { "Reference: $it." } ?: "They added a photo of the payment."
        return NotificationMessage(
            "$payer paid you ${money(amount, currency)}",
            "$proof Confirm it once you've received it, or dispute it.",
        )
    }

    fun settlementConfirmed(
        recipient: String,
        amount: Long,
        currency: String,
    ) = NotificationMessage("$recipient confirmed your payment of ${money(amount, currency)}")

    fun settlementDisputed(
        recipient: String,
        amount: Long,
        currency: String,
        reason: String,
    ) = NotificationMessage("$recipient disputed your payment of ${money(amount, currency)}", reason)

    fun settlementCancelled(
        payer: String,
        amount: Long,
        currency: String,
    ) = NotificationMessage("$payer cancelled their payment of ${money(amount, currency)}")

    fun memberLeft(
        member: String,
        group: String,
    ) = NotificationMessage("$member left $group")

    /** A negative [balance] is owed by the person, a positive one to them. */
    fun balanceReminder(
        balance: Long,
        currency: String,
        group: String,
    ) = if (balance < 0) {
        NotificationMessage("You owe ${money(-balance, currency)} in $group", "Settle up when you can.")
    } else {
        NotificationMessage("You're owed ${money(balance, currency)} in $group", "Confirm payments in the app when they arrive.")
    }

    fun memberJoined(
        member: String,
        group: String,
    ) = NotificationMessage("$member joined $group")

    fun groupArchived(
        admin: String,
        group: String,
    ) = NotificationMessage("$admin archived $group", "Nothing can be added or changed until an admin reactivates it.")

    fun groupReactivated(
        admin: String,
        group: String,
    ) = NotificationMessage("$admin reactivated $group", "Expenses and payments can be added again.")

    fun joinRequested(
        person: String,
        group: String,
    ) = NotificationMessage("$person asked to join $group", "Approve or reject the request.")

    fun joinApproved(group: String) = NotificationMessage("Your request to join $group was approved", "You're now a member.")

    fun joinRejected(group: String) = NotificationMessage("Your request to join $group was declined")

    fun memberRemoved(group: String) = NotificationMessage("You were removed from $group")

    fun recurringExpensePaused(
        title: String,
        reason: String,
    ) = NotificationMessage("$title stopped repeating", reason)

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
