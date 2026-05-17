package com.devspace.fairshareapi.features.groups.controller

import com.devspace.fairshareapi.features.groups.dto.AcceptInvitationRequest
import com.devspace.fairshareapi.features.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.features.groups.service.InvitationService
import jakarta.validation.Valid
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/invitations")
class InvitationController(
    private val invitationService: InvitationService
) {

    @PreAuthorize("isAuthenticated()")
    @PostMapping("/accept")
    fun inviteGroupMember(@Valid @RequestBody request: AcceptInvitationRequest): GroupDetailDTO {
        return invitationService.acceptInvitation(request)
    }

}
