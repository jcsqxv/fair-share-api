package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.notifications.domain.EmailCategory
import com.devspace.fairshareapi.notifications.domain.EmailOutbox
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.users.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.UUID

/** Every kind of email gets the same layout: its message, a link to act on it and a way to turn it off. */
class EmailRendererTest {
    private val tokens = UnsubscribeTokens("test-unsubscribe-secret-of-at-least-32-chars")
    private val renderer = EmailRenderer(frontendUrl = "https://app.example", apiUrl = "https://api.example", tokens = tokens)
    private val ama = User(email = "ama@example.com", displayName = "Ama")
    private val groupId = UUID.randomUUID()
    private val resourceId = UUID.randomUUID()

    @Test
    fun `an email carries its subject, message, group and a link to the thing it is about`() {
        val email = renderer.render(outbox(NotificationType.RECURRING_EXPENSE_PAUSED, ResourceType.RECURRING_EXPENSE), ama, "Flat 4")

        assertThat(email.to).isEqualTo("ama@example.com")
        assertThat(email.subject).isEqualTo("Kofi added Rent")
        val link = "https://app.example/groups/$groupId/recurring-expenses/$resourceId"
        assertThat(email.text).contains("Kofi added Rent", "USD 1,200.00", "Flat 4", "View the recurring expense: $link")
        assertThat(email.html).contains("<h1", "Kofi added Rent", "USD 1,200.00", "Flat 4", "href=\"$link\"", "View the recurring expense")
    }

    @Test
    fun `the HTML has one button, the link written out under it, and nothing that needs loading`() {
        val email = renderer.render(outbox(NotificationType.BALANCE_REMINDER, ResourceType.GROUP), ama, "Flat 4")

        val link = "https://app.example/groups/$groupId/balances"
        assertThat(email.html).contains("FairShare</td>", ">See your balances</a>", ">$link</a>")
        assertThat(email.html).doesNotContain("<img", "border-radius", "box-shadow", "url(")
        assertThat(email.html.indexOf(">$link</a>")).isGreaterThan(email.html.indexOf(">See your balances</a>"))
    }

    @Test
    fun `in dark mode the email is on the same dark grey as the app`() {
        val email = renderer.render(outbox(NotificationType.BALANCE_REMINDER, ResourceType.GROUP), ama, "Flat 4")

        assertThat(email.html).contains(
            ".page { background: #18181c !important; }",
            ".button a { color: #18181c !important; }",
            ".footer { border-color: #3b3b44 !important; }",
        )
    }

    @Test
    fun `each kind of link points at the right page`() {
        fun linkOf(
            type: NotificationType,
            resourceType: ResourceType,
        ) = renderer.render(outbox(type, resourceType), ama, "Flat 4").text

        assertThat(linkOf(NotificationType.SETTLEMENT_INITIATED, ResourceType.SETTLEMENT))
            .contains("Check the payment: https://app.example/groups/$groupId/settlements/$resourceId")
        assertThat(linkOf(NotificationType.RECURRING_EXPENSE_PAUSED, ResourceType.RECURRING_EXPENSE))
            .contains("https://app.example/groups/$groupId/recurring-expenses/$resourceId")
        assertThat(linkOf(NotificationType.EXPENSE_OBJECTED, ResourceType.EXPENSE))
            .contains("https://app.example/groups/$groupId/expenses/$resourceId")
        assertThat(linkOf(NotificationType.MEMBER_LEFT, ResourceType.MEMBER)).contains("https://app.example/groups/$groupId\n")
        // Someone removed can no longer open the group
        assertThat(linkOf(NotificationType.MEMBER_REMOVED, ResourceType.MEMBER))
            .contains("Open FairShare: https://app.example\n")
            .doesNotContain("/groups/")
    }

    @Test
    fun `every kind of notification has an email`() {
        NotificationType.entries.forEach {
            val email = renderer.render(outbox(it, ResourceType.GROUP), ama, "Flat 4")
            assertThat(email.text).describedAs(it.name).contains("Kofi added Rent", "https://app.example")
            assertThat(email.html).describedAs(it.name).contains("<a href=")
        }
    }

    @Test
    fun `an email about the account says what to do if it wasn't the person, and can't be turned off`() {
        val payment = renderer.render(outbox(NotificationType.PAYMENT_DETAILS_CHANGED, ResourceType.GROUP), ama, null)
        val address = renderer.render(outbox(NotificationType.EMAIL_CHANGED, ResourceType.GROUP), ama, null)

        assertThat(payment.text).contains("If this wasn't you, change your password now")
        assertThat(address.text).contains("If this wasn't you, open FairShare where you're still signed in, change your email back")
        listOf(payment, address).forEach {
            assertThat(
                it.text,
            ).contains("Open your account: https://app.example/account", "because it's about the security of your account")
            assertThat(it.html).contains("href=\"https://app.example/account\"", "If this wasn&#39;t you")
            assertThat(it.text + it.html).doesNotContain("unsubscribe", "Turn off", "null")
            assertThat(it.headers).isEmpty()
        }
    }

    @Test
    fun `the footer and headers unsubscribe from that kind of email only`() {
        val activity = renderer.render(outbox(NotificationType.SETTLEMENT_CONFIRMED, ResourceType.SETTLEMENT), ama, "Flat 4")
        val reminder = renderer.render(outbox(NotificationType.BALANCE_REMINDER, ResourceType.GROUP), ama, "Flat 4")

        val activityToken = tokens.issue(ama.id, EmailCategory.ACTIVITY)
        assertThat(activity.text).contains("Turn off activity emails: https://app.example/unsubscribe?token=$activityToken")
        assertThat(activity.headers).containsEntry(
            "List-Unsubscribe",
            "<https://api.example/api/v1/email/unsubscribe?token=$activityToken>",
        )
        assertThat(activity.headers).containsEntry("List-Unsubscribe-Post", "List-Unsubscribe=One-Click")

        val reminderToken = tokens.issue(ama.id, EmailCategory.REMINDERS)
        assertThat(reminder.text).contains("Turn off balance reminders: https://app.example/unsubscribe?token=$reminderToken")
        assertThat(reminder.headers["List-Unsubscribe"]).contains(reminderToken)
    }

    @Test
    fun `text from people is escaped in the HTML`() {
        val email =
            renderer.render(
                outbox(
                    NotificationType.SETTLEMENT_DISPUTED,
                    ResourceType.SETTLEMENT,
                    title = "Kofi <b>disputed</b>",
                    body = "<script>x</script>",
                ),
                ama,
                "Tom & Jerry's",
            )

        assertThat(email.html).doesNotContain("<script>", "<b>").contains("&lt;script&gt;", "Tom &amp; Jerry&#39;s")
        assertThat(email.text).contains("<script>x</script>", "Tom & Jerry's")
    }

    @Test
    fun `an email without a group leaves the group line out`() {
        val email = renderer.render(outbox(NotificationType.MEMBER_REMOVED, ResourceType.MEMBER), ama, null)

        assertThat(email.text).doesNotContain("You're getting this because")
        assertThat(email.text).contains("Kofi added Rent")
    }

    private fun outbox(
        type: NotificationType,
        resourceType: ResourceType,
        title: String = "Kofi added Rent",
        body: String = "USD 1,200.00",
    ) = EmailOutbox(
        userId = ama.id,
        notificationType = type,
        subject = title,
        body = body,
        groupId = groupId,
        resourceType = resourceType,
        resourceId = resourceId,
    )
}
