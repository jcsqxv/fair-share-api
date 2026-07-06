package com.devspace.fairshareapi.groups.controller


import com.devspace.fairshareapi.groups.dto.*
import com.devspace.fairshareapi.groups.service.GroupService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import java.util.*

@RestController
@RequestMapping("/api/v1/groups")
class GroupController(
    private val groupService: GroupService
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
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun archiveGroup(@PathVariable groupId: UUID) {
        return groupService.archiveGroup(groupId)
    }

    @PostMapping("/{groupId}/reactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun reactivateGroup(@PathVariable groupId: UUID) {
        return groupService.reactivateGroup(groupId)
    }

    @GetMapping("/{groupId}/members")
    fun getGroupMembers(@PathVariable groupId: UUID): List<GroupMemberDTO> {
        return groupService.getGroupMembers(groupId)
    }

    @PatchMapping("/{groupId}/members/{targetUserId}/role")
    fun updateMemberRole(
        @PathVariable groupId: UUID,
        @PathVariable targetUserId: UUID,
        @Valid @RequestBody request: UpdateMemberRoleRequest
    ): GroupMemberDTO {
        return groupService.updateMemberRole(groupId, targetUserId, request)
    }
}
