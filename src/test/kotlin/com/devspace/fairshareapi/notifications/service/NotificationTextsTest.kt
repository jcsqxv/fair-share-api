package com.devspace.fairshareapi.notifications.service

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class NotificationTextsTest {
    @Test
    fun `money is shown in major units with the currency's own decimals`() {
        assertThat(NotificationTexts.money(120000, "USD")).isEqualTo("USD 1,200.00")
        assertThat(NotificationTexts.money(5, "usd")).isEqualTo("USD 0.05")
        assertThat(NotificationTexts.money(1200, "JPY")).isEqualTo("JPY 1,200")
        assertThat(NotificationTexts.money(1234567, "KWD")).isEqualTo("KWD 1,234.567")
    }

    @Test
    fun `expense messages name who did it, the expense and its amount`() {
        assertThat(NotificationTexts.expenseAdded("Ama", "Rent", 120000, "USD", recurring = false))
            .isEqualTo(NotificationMessage("Ama added Rent", "USD 1,200.00"))
        assertThat(NotificationTexts.expenseAdded("Ama", "Rent", 120000, "USD", recurring = true))
            .isEqualTo(NotificationMessage("Rent was added", "USD 1,200.00, from a recurring expense set up by Ama"))
        assertThat(NotificationTexts.expenseEdited("Kofi", "Rent", 130000, "USD"))
            .isEqualTo(NotificationMessage("Kofi edited Rent", "Now USD 1,300.00"))
        assertThat(NotificationTexts.expenseDeleted("Kofi", "Rent", 130000, "USD"))
            .isEqualTo(NotificationMessage("Kofi deleted Rent", "It was USD 1,300.00"))
    }

    @Test
    fun `settlement messages say who paid or answered, and a dispute gives its reason`() {
        assertThat(NotificationTexts.settlementInitiated("Kofi", 3000, "USD", reference = "MOMO-123"))
            .isEqualTo(
                NotificationMessage("Kofi paid you USD 30.00", "Reference: MOMO-123. Confirm it once you've received it, or dispute it."),
            )
        assertThat(NotificationTexts.settlementInitiated("Kofi", 3000, "USD", reference = null))
            .isEqualTo(
                NotificationMessage(
                    "Kofi paid you USD 30.00",
                    "They added a photo of the payment. Confirm it once you've received it, or dispute it.",
                ),
            )
        assertThat(NotificationTexts.settlementConfirmed("Ama", 3000, "USD"))
            .isEqualTo(NotificationMessage("Ama confirmed your payment of USD 30.00"))
        assertThat(NotificationTexts.settlementDisputed("Ama", 3000, "USD", "Wrong amount"))
            .isEqualTo(NotificationMessage("Ama disputed your payment of USD 30.00", "Wrong amount"))
        assertThat(NotificationTexts.settlementCancelled("Kofi", 3000, "USD"))
            .isEqualTo(NotificationMessage("Kofi cancelled their payment of USD 30.00"))
    }

    @Test
    fun `member and recurring expense messages`() {
        assertThat(NotificationTexts.memberLeft("Yaw", "Flat 4"))
            .isEqualTo(NotificationMessage("Yaw left Flat 4"))
        assertThat(NotificationTexts.balanceReminder(-3000, "USD", "Flat 4"))
            .isEqualTo(NotificationMessage("You owe USD 30.00 in Flat 4", "Settle up when you can."))
        assertThat(NotificationTexts.balanceReminder(6000, "USD", "Flat 4"))
            .isEqualTo(NotificationMessage("You're owed USD 60.00 in Flat 4", "Confirm payments in the app when they arrive."))
        assertThat(NotificationTexts.memberJoined("Yaw", "Flat 4"))
            .isEqualTo(NotificationMessage("Yaw joined Flat 4"))
        assertThat(NotificationTexts.groupArchived("Ama", "Flat 4"))
            .isEqualTo(NotificationMessage("Ama archived Flat 4", "Nothing can be added or changed until an admin reactivates it."))
        assertThat(NotificationTexts.groupReactivated("Ama", "Flat 4"))
            .isEqualTo(NotificationMessage("Ama reactivated Flat 4", "Expenses and payments can be added again."))
        assertThat(NotificationTexts.memberRemoved("Flat 4"))
            .isEqualTo(NotificationMessage("You were removed from Flat 4"))
        assertThat(NotificationTexts.recurringExpensePaused("Rent", "Yaw is not an active member of the group."))
            .isEqualTo(NotificationMessage("Rent stopped repeating", "Yaw is not an active member of the group."))
    }

    @Test
    fun `a message fits the notification's columns`() {
        val long = NotificationMessage("t".repeat(300), "b".repeat(600)).fitted()

        assertThat(long.title).hasSize(255).endsWith("…")
        assertThat(long.body).hasSize(500).endsWith("…")
        assertThat(NotificationMessage("Short").fitted()).isEqualTo(NotificationMessage("Short"))
    }
}
