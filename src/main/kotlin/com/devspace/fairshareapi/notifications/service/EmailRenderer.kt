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
        // Emails about the security of the account can't be turned off
        val turnOff = category?.let { turnOff(it, to) }
        // The stored body is the title when the notification has no body of its own
        val body = listOfNotNull(shown.body.takeIf { it != subject }, ifItWasNotYou(email.notificationType)).takeIf { it.isNotEmpty() }
        val why =
            if (category == null) {
                "You always get this email, because it's about the security of your account."
            } else {
                groupName?.let { "You're getting this because you're in $it." }
            }

        val text =
            buildString {
                appendLine(subject)
                body?.forEach { appendLine().appendLine(it) }
                appendLine().appendLine("${action.label}: ${action.url}")
                appendLine().appendLine("--")
                why?.let { appendLine(it) }
                turnOff?.let { appendLine("${it.label}: ${it.url}") }
            }

        val html = html(subject, body.orEmpty(), action, why, turnOff)

        return EmailMessage(
            to = email.recipient ?: to.email,
            subject = subject,
            text = text,
            html = html,
            headers =
                turnOff
                    ?.let {
                        mapOf(
                            // RFC 8058 one-click unsubscribe: mail apps post to this link
                            "List-Unsubscribe" to "<$apiUrl/api/v1/email/unsubscribe?token=${it.token}>",
                            "List-Unsubscribe-Post" to "List-Unsubscribe=One-Click",
                        )
                    }.orEmpty(),
        )
    }

    private fun turnOff(
        category: EmailCategory,
        person: User,
    ): TurnOff {
        val token = tokens.issue(person.id, category)
        val kind = if (category == EmailCategory.REMINDERS) "balance reminders" else "activity emails"
        return TurnOff("Turn off $kind", "$frontendUrl/unsubscribe?token=$token", token)
    }

    /** What to do about a change to the account that the person didn't make. */
    private fun ifItWasNotYou(type: NotificationType): String? =
        when (type) {
            NotificationType.PAYMENT_DETAILS_CHANGED -> {
                "If this wasn't you, change your password now, then check where you get paid. Someone may be using your account."
            }

            NotificationType.EMAIL_CHANGED -> {
                "If this wasn't you, open FairShare where you're still signed in, change your email back and choose a new password."
            }

            else -> {
                null
            }
        }

    // The same layout as Keycloak's emails, in keycloak-theme/src/email: change both together.
    // Email programs need tables and inline styles. The style block only adds dark colours.
    private fun html(
        title: String,
        body: List<String>,
        action: Action,
        why: String?,
        turnOff: TurnOff?,
    ): String {
        val link = esc(action.url)
        val label = esc(action.label)
        val font = "font-family:Arial,Helvetica,sans-serif"
        val message =
            body.joinToString("") {
                // The changes to someone's payment details are one a line
                val shown = if (turnOff == null) esc(it).replace("\n", "<br>") else esc(it)
                """<p style="margin:0 0 24px">$shown</p>"""
            }
        val unsubscribe = turnOff?.let { """<a href="${esc(it.url)}" style="color:#5c5c66">${it.label}</a>""" }
        val footer = listOfNotNull(why?.let(::esc), unsubscribe).joinToString("<br>")

        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="color-scheme" content="light dark">
            <meta name="supported-color-schemes" content="light dark">
            <style>
              :root { color-scheme: light dark; supported-color-schemes: light dark; }
              @media (prefers-color-scheme: dark) {
                .page { background: #18181c !important; }
                .text, .text a { color: #f4f4f6 !important; }
                .button { background: #f4f4f6 !important; }
                .button a { color: #18181c !important; }
                .footer, .footer a { color: #ababb6 !important; }
                .footer { border-color: #3b3b44 !important; }
              }
            </style>
            </head>
            <body class="page" style="margin:0;padding:0;background:#ffffff">
            <table class="page" role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" bgcolor="#ffffff" style="background:#ffffff">
            <tr><td align="center" style="padding:24px 16px">
            <!--[if mso]><table role="presentation" width="560" cellpadding="0" cellspacing="0" border="0"><tr><td><![endif]-->
            <table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="max-width:560px">
            <tr><td class="text" align="left" style="padding:0 0 32px;$font;font-size:20px;line-height:24px;font-weight:bold;color:#17171c">FairShare</td></tr>
            <tr><td class="text" align="left" style="$font;font-size:16px;line-height:24px;color:#17171c;word-break:break-word">
            <h1 style="margin:0 0 16px;font-size:28px;line-height:34px;font-weight:bold">${esc(title)}</h1>
            $message
            <table role="presentation" cellpadding="0" cellspacing="0" border="0" style="margin:0 0 24px">
            <tr><td class="button" align="center" bgcolor="#17171c" style="background:#17171c;mso-padding-alt:14px 24px"><a href="$link" style="display:inline-block;padding:14px 24px;font-weight:bold;line-height:20px;color:#ffffff;text-decoration:none">$label</a></td></tr>
            </table>
            <p style="margin:0 0 32px;font-size:13px;line-height:20px;word-break:break-all;overflow-wrap:anywhere"><a href="$link" style="color:#17171c">$link</a></p>
            </td></tr>
            <tr><td class="footer" align="left" style="padding:16px 0 0;border-top:1px solid #dadae0;$font;font-size:13px;line-height:20px;color:#5c5c66">
            $footer
            </td></tr>
            </table>
            <!--[if mso]></td></tr></table><![endif]-->
            </td></tr>
            </table>
            </body>
            </html>
            """.trimIndent()
    }

    private data class Action(
        val label: String,
        val url: String,
    )

    private data class TurnOff(
        val label: String,
        val url: String,
        val token: String,
    )

    /** Where each kind of email sends the person, and what the button says. */
    private fun action(email: EmailOutbox): Action {
        val group = email.groupId?.let { "$frontendUrl/groups/$it" }
        val resource =
            when (email.resourceType) {
                ResourceType.SETTLEMENT -> group?.let { "$it/settlements/${email.resourceId}" }
                ResourceType.RECURRING_EXPENSE -> group?.let { "$it/recurring-expenses/${email.resourceId}" }
                ResourceType.JOIN_REQUEST -> group?.let { "$it/join-requests" }
                ResourceType.EXPENSE, ResourceType.GROUP, ResourceType.MEMBER, null -> group
            } ?: group
        val openGroup = Action("Open the group", group ?: frontendUrl)

        return when (email.notificationType) {
            NotificationType.SETTLEMENT_INITIATED, NotificationType.SETTLEMENT_PROOF_SENT -> {
                Action(
                    "Check the payment",
                    resource ?: frontendUrl,
                )
            }

            NotificationType.SETTLEMENT_CONFIRMED,
            NotificationType.SETTLEMENT_DISPUTED,
            NotificationType.SETTLEMENT_CANCELLED,
            -> {
                Action("View the payment", resource ?: frontendUrl)
            }

            NotificationType.RECURRING_EXPENSE_PAUSED -> {
                Action("View the recurring expense", resource ?: frontendUrl)
            }

            NotificationType.BALANCE_REMINDER -> {
                Action("See your balances", group?.let { "$it/balances" } ?: frontendUrl)
            }

            NotificationType.EXPENSE_OBJECTED,
            NotificationType.EXPENSE_OBJECTION_ANSWERED,
            NotificationType.EXPENSE_OBJECTION_INSISTED,
            NotificationType.EXPENSE_OBJECTION_ENDED,
            -> {
                Action("View the expense", group?.let { "$it/expenses/${email.resourceId}" } ?: frontendUrl)
            }

            NotificationType.EXPENSE_ADDED,
            NotificationType.EXPENSE_EDITED,
            NotificationType.EXPENSE_DELETED,
            NotificationType.EXPENSE_RESTORED,
            NotificationType.COMMENT_ADDED,
            NotificationType.MEMBER_JOINED,
            NotificationType.MEMBER_LEFT,
            NotificationType.GROUP_ARCHIVED,
            NotificationType.GROUP_REACTIVATED,
            -> {
                openGroup
            }

            NotificationType.JOIN_REQUESTED -> {
                Action("Review the request", resource ?: frontendUrl)
            }

            NotificationType.JOIN_APPROVED -> {
                openGroup
            }

            NotificationType.PAYMENT_DETAILS_CHANGED, NotificationType.EMAIL_CHANGED -> {
                Action("Open your account", "$frontendUrl/account")
            }

            // They can't open the group
            NotificationType.MEMBER_REMOVED, NotificationType.JOIN_REJECTED -> {
                Action("Open FairShare", frontendUrl)
            }
        }
    }

    private fun esc(value: String): String = HtmlUtils.htmlEscape(value, "UTF-8")
}
