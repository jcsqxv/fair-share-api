package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.groups.dto.GroupInviteDTO
import com.devspace.fairshareapi.groups.dto.GroupInviteEntryDTO
import com.devspace.fairshareapi.groups.dto.InviteDurationRequest
import com.devspace.fairshareapi.groups.dto.JoinGroupRequest
import com.devspace.fairshareapi.groups.dto.JoinRequestDTO
import com.devspace.fairshareapi.groups.dto.JoinResult
import com.devspace.fairshareapi.groups.service.GroupInviteService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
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
    ): GroupInviteDTO = groupInviteService.getInvites(groupId)

    @PostMapping("/{groupId}/invites/activate")
    fun activateInvite(
        @PathVariable groupId: UUID,
        @Valid @RequestBody request: InviteDurationRequest,
    ): GroupInviteEntryDTO = groupInviteService.activate(groupId, request.duration!!)

    @PostMapping("/{groupId}/invites/deactivate")
    fun deactivateInvite(
        @PathVariable groupId: UUID,
        @Valid @RequestBody request: InviteDurationRequest,
    ): GroupInviteEntryDTO = groupInviteService.deactivate(groupId, request.duration!!)

    /** 200 with the group when joined at once; 202 with the request when an admin must approve. */
    @Operation(
        description =
            "`409 GROUP_FULL` when the group has no room, and `409 GROUP_LIMIT_REACHED` when the caller is already in as many " +
                "groups as a person can be. Both also for asking to join; a request that already waits is answered as before.",
    )
    @PostMapping("/join")
    @ApiResponse(
        responseCode = "200",
        description = "Joined",
        content = [Content(schema = Schema(implementation = GroupDetailDTO::class))],
    )
    @ApiResponse(
        responseCode = "202",
        description = "Waiting for an admin to approve",
        content = [Content(schema = Schema(implementation = JoinRequestDTO::class))],
    )
    fun joinGroup(
        @Valid @RequestBody request: JoinGroupRequest,
    ): ResponseEntity<Any> =
        when (val result = groupInviteService.join(request.code)) {
            is JoinResult.Joined -> ResponseEntity.ok(result.group)
            is JoinResult.Requested -> ResponseEntity.accepted().body(result.request)
        }
}
