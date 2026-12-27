package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.dto.InvitePreviewDTO
import com.devspace.fairshareapi.groups.service.GroupInviteService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Invite links as seen by the people they are sent to. */
@RestController
@RequestMapping("/api/v1/invites")
class InviteController(
    private val groupInviteService: GroupInviteService,
) {
    /** Which group a link is for, before joining. Looking doesn't use the link. */
    @GetMapping("/{code}")
    fun getInvite(
        @PathVariable code: String,
    ): InvitePreviewDTO = groupInviteService.preview(code)
}
