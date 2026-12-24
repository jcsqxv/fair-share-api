package com.devspace.fairshareapi.notifications.controller

import com.devspace.fairshareapi.notifications.domain.EmailCategory
import com.devspace.fairshareapi.notifications.service.EmailUnsubscribeService
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class UnsubscribedDTO(
    val unsubscribed: EmailCategory,
)

/**
 * Public, so the link in an email works without logging in; the signed token is the proof. POST only:
 * mail scanners open links, and one-click unsubscribe (RFC 8058) posts to the List-Unsubscribe link.
 */
@RestController
@RequestMapping("/api/v1/email/unsubscribe")
class EmailUnsubscribeController(
    private val emailUnsubscribeService: EmailUnsubscribeService,
) {
    @PostMapping
    fun unsubscribe(
        @RequestParam token: String,
    ): UnsubscribedDTO = UnsubscribedDTO(emailUnsubscribeService.unsubscribe(token))
}
