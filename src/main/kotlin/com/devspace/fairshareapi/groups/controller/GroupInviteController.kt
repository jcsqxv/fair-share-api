package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.groups.dto.GroupInviteDTO
import com.devspace.fairshareapi.groups.dto.GroupInviteEntryDTO
import com.devspace.fairshareapi.groups.dto.InviteDurationRequest
import com.devspace.fairshareapi.groups.dto.JoinGroupRequest
import com.devspace.fairshareapi.groups.service.GroupInviteService
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/groups")
class GroupInviteController(
    private val groupInviteService: GroupInviteService,
) {
    @GetMapping("/{groupId}/invites")
    fun getInvites(
        @PathVariable groupId: UUID,
    ): ResponseEntity<GroupInviteDTO> {
        val response = groupInviteService.getInvites(groupId)
        return ResponseEntity.ok(response)
    }

    @PostMapping("/{groupId}/invites/activate")
    fun activateInvite(
        @PathVariable groupId: UUID,
        @Valid @RequestBody request: InviteDurationRequest,
    ): ResponseEntity<GroupInviteEntryDTO> {
        val response = groupInviteService.activate(groupId, request.duration!!)
        return ResponseEntity.ok(response)
    }

    @PostMapping("/{groupId}/invites/deactivate")
    fun deactivateInvite(
        @PathVariable groupId: UUID,
        @Valid @RequestBody request: InviteDurationRequest,
    ): ResponseEntity<GroupInviteEntryDTO> {
        val response = groupInviteService.deactivate(groupId, request.duration!!)
        return ResponseEntity.ok(response)
    }

    @PostMapping("/join")
    fun joinGroup(
        @Valid @RequestBody request: JoinGroupRequest,
    ): ResponseEntity<GroupDetailDTO> {
        val response = groupInviteService.join(request.code)
        return ResponseEntity.ok(response)
    }
}
