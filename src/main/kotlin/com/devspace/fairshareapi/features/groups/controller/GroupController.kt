package com.devspace.fairshareapi.features.groups.controller

import com.devspace.fairshareapi.features.groups.dto.*
import com.devspace.fairshareapi.features.groups.service.GroupService
import com.devspace.fairshareapi.features.groups.service.InvitationService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import java.util.*

@RestController
@RequestMapping("/api/v1/groups")
class GroupController(
    private val groupService: GroupService,
    private val invitationService: InvitationService
) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun createGroup(@Valid @RequestBody request: CreateGroupRequest): GroupDetailDTO {
        return groupService.createGroup(request)
    }

    @GetMapping
    fun getGroups(): List<GroupSummaryDTO> {
        return groupService.getGroups()
    }

    @GetMapping("/{groupId}")
    fun getGroup(@PathVariable groupId: UUID): GroupDetailDTO {
        return groupService.getGroup(groupId)
    }

    @PatchMapping("/{groupId}")
    fun updateGroupInfo(@PathVariable groupId: UUID, @Valid @RequestBody request: UpdateGroupRequest): GroupDetailDTO {
        return groupService.updateGroupInfo(groupId, request)
    }

    @PostMapping("/{groupId}/archive")
    fun archiveGroup(@PathVariable groupId: UUID): GroupDetailDTO {
        return groupService.archiveGroup(groupId)
    }

    @PostMapping("/{groupId}/reactivate")
    fun reactivateGroup(@PathVariable groupId: UUID): GroupDetailDTO {
        return groupService.reactivateGroup(groupId)
    }

    @PostMapping("/{groupId}/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    fun inviteGroupMember(@PathVariable groupId: UUID, @Valid @RequestBody request: InviteMemberRequest): InvitationDTO {
        return invitationService.inviteMember(groupId, request)
    }

    @PostMapping("/join-code")
    fun joinByCode(@Valid @RequestBody request: JoinByCodeRequest): GroupDetailDTO {
        return groupService.joinByCode(request)
    }

    @PostMapping("/join-link")
    fun joinByInviteLink(@Valid @RequestBody request: JoinByLinkRequest): GroupDetailDTO {
        return groupService.joinByInviteLink(request)
    }
}
