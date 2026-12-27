package com.devspace.fairshareapi.notifications.service

import com.devspace.fairshareapi.notifications.domain.EmailCategory
import com.devspace.fairshareapi.notifications.domain.EmailOutbox
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.users.domain.User
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.util.HtmlUtils

/**
 * Lays out every email the same way: the notification's title and body, the group, a link to
 * act on it, and a footer to turn that kind of email off. The text comes from [NotificationTexts]; what
 * differs by kind is the link and its label. HTML is escaped, as titles carry what people typed.
 */
@Component
class EmailRenderer(
    @param:Value($$"${app.frontend.url}") private val frontendUrl: String,
    @param:Value($$"${app.api.url}") private val apiUrl: String,
    private val tokens: UnsubscribeTokens,
) {
    fun render(
        email: EmailOutbox,
        to: User,
        groupName: String?,
        // The subject and body with the name filled in, as EmailOutboxService does
        shown: NotificationMessage = NotificationMessage(email.subject, email.body),
    ): EmailMessage {
        val subject = shown.title
        val action = action(email)
        val category = EmailCategory.of(email.notificationType)
        val token = tokens.issue(to.id, category)
        val unsubscribe = "$frontendUrl/unsubscribe?token=$token"
        val kind = if (category == EmailCategory.REMINDERS) "balance reminders" else "activity emails"
        // The stored body is the title when the notification has no body of its own
        val body = shown.body.takeIf { it != subject }
        val why = groupName?.let { "You're getting this because you're in $it." }

        val text =
            buildString {
                appendLine(subject)
                body?.let { appendLine().appendLine(it) }
                appendLine().appendLine("${action.label}: ${action.url}")
                appendLine().appendLine("--")
                why?.let { appendLine(it) }
                appendLine("Turn off $kind: $unsubscribe")
            }

        val html =
            """
            <!DOCTYPE html>
            <html><body style="margin:0;padding:24px;background:#f6f6f6;font-family:Arial,Helvetica,sans-serif;color:#1f1f1f">
            <div style="max-width:560px;margin:0 auto;background:#ffffff;border-radius:8px;padding:24px">
            <h1 style="font-size:20px;margin:0 0 12px">${esc(subject)}</h1>
            ${body?.let { "<p style=\"font-size:15px;line-height:1.5;margin:0 0 20px\">${esc(it)}</p>" } ?: ""}
            <p style="margin:0 0 8px"><a href="${esc(
                action.url,
            )}" style="display:inline-block;background:#1a73e8;color:#ffffff;text-decoration:none;padding:10px 16px;border-radius:6px">${esc(
                action.label,
            )}</a></p>
            </div>
            <p style="max-width:560px;margin:16px auto 0;font-size:12px;color:#6b6b6b">
            ${why?.let { "${esc(it)}<br>" } ?: ""}<a href="${esc(unsubscribe)}" style="color:#6b6b6b">Turn off $kind</a>
            </p>
            </body></html>
            """.trimIndent()

        return EmailMessage(
            to = to.email,
            subject = subject,
            text = text,
            html = html,
            headers =
                mapOf(
                    // RFC 8058 one-click unsubscribe: mail apps post to this link
                    "List-Unsubscribe" to "<$apiUrl/api/v1/email/unsubscribe?token=$token>",
                    "List-Unsubscribe-Post" to "List-Unsubscribe=One-Click",
                ),
        )
    }

    private data class Action(
        val label: String,
        val url: String,
    )

    /** Where each kind of email sends the person, and what the button says. */
    private fun action(email: EmailOutbox): Action {
        val group = email.groupId?.let { "$frontendUrl/groups/$it" }
        val resource =
            when (email.resourceType) {
                ResourceType.EXPENSE -> group?.let { "$it/expenses/${email.resourceId}" }
                ResourceType.SETTLEMENT -> group?.let { "$it/settlements/${email.resourceId}" }
                ResourceType.RECURRING_EXPENSE -> group?.let { "$it/recurring-expenses/${email.resourceId}" }
                ResourceType.JOIN_REQUEST -> group?.let { "$it/join-requests" }
                ResourceType.GROUP, ResourceType.MEMBER, null -> group
            } ?: group
        val openGroup = Action("Open the group", group ?: frontendUrl)

        return when (email.notificationType) {
            NotificationType.EXPENSE_ADDED,
            NotificationType.EXPENSE_EDITED,
            NotificationType.EXPENSE_RESTORED,
            -> Action("View the expense", resource ?: frontendUrl)

            // Its page is gone
            NotificationType.EXPENSE_DELETED -> openGroup

            NotificationType.SETTLEMENT_INITIATED -> Action("Confirm or dispute it", resource ?: frontendUrl)

            NotificationType.SETTLEMENT_CONFIRMED,
            NotificationType.SETTLEMENT_DISPUTED,
            NotificationType.SETTLEMENT_CANCELLED,
            -> Action("View the payment", resource ?: frontendUrl)

            NotificationType.RECURRING_EXPENSE_PAUSED -> Action("View the recurring expense", resource ?: frontendUrl)

            NotificationType.BALANCE_REMINDER -> Action("See your balances", group?.let { "$it/balances" } ?: frontendUrl)

            NotificationType.MEMBER_JOINED,
            NotificationType.MEMBER_LEFT,
            NotificationType.GROUP_ARCHIVED,
            NotificationType.GROUP_REACTIVATED,
            -> openGroup

            NotificationType.JOIN_REQUESTED -> Action("Review the request", resource ?: frontendUrl)

            NotificationType.JOIN_APPROVED -> openGroup

            // They can't open the group
            NotificationType.MEMBER_REMOVED, NotificationType.JOIN_REJECTED -> Action("Open FairShare", frontendUrl)
        }
    }

    private fun esc(value: String): String = HtmlUtils.htmlEscape(value, "UTF-8")
}
