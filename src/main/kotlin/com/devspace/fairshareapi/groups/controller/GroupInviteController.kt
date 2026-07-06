package com.devspace.fairshareapi.groups.controller


import com.devspace.fairshareapi.groups.dto.*
import com.devspace.fairshareapi.groups.service.GroupInviteService
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import java.util.*

@RestController
@RequestMapping("/api/v1/groups")
class GroupInviteController(
    private val groupInviteService: GroupInviteService
) {

    @GetMapping("/{groupId}/invites")
    fun getInvites(@PathVariable groupId: UUID): ResponseEntity<GroupInviteDTO> {
        val response = groupInviteService.getInvites(groupId)
        return ResponseEntity.ok(response)
    }

    @PostMapping("/{groupId}/invites/activate")
    fun activateInvite(
        @PathVariable groupId: UUID,
        @Valid @RequestBody request: InviteDurationRequest
    ): ResponseEntity<GroupInviteEntryDTO> {
        val response = groupInviteService.activate(groupId, request.duration!!)
        return ResponseEntity.ok(response)
    }

    @PostMapping("/{groupId}/invites/deactivate")
    fun deactivateInvite(
        @PathVariable groupId: UUID,
        @Valid @RequestBody request: InviteDurationRequest
    ): ResponseEntity<GroupInviteEntryDTO> {
        val response = groupInviteService.deactivate(groupId, request.duration!!)
        return ResponseEntity.ok(response)
    }

    @PostMapping("/join")
    fun joinGroup(
        @Valid @RequestBody request: JoinGroupRequest
    ): ResponseEntity<GroupDetailDTO> {
        val response = groupInviteService.join(request.code)
        return ResponseEntity.ok(response)
    }
}
