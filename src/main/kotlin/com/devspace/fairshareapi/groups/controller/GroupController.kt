package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.dto.CreateGroupRequest
import com.devspace.fairshareapi.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.groups.dto.GroupFilterRequest
import com.devspace.fairshareapi.groups.dto.GroupMemberDTO
import com.devspace.fairshareapi.groups.dto.GroupSummaryDTO
import com.devspace.fairshareapi.groups.dto.ShowPhoneNumberRequest
import com.devspace.fairshareapi.groups.dto.UpdateGroupRequest
import com.devspace.fairshareapi.groups.dto.UpdateMemberRoleRequest
import com.devspace.fairshareapi.groups.service.GroupService
import io.swagger.v3.oas.annotations.Operation
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.web.PageableDefault
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/groups")
class GroupController(
    private val groupService: GroupService,
) {
    @Operation(description = "`409 GROUP_LIMIT_REACHED` when the caller is already in as many groups as a person can be.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun createGroup(
        @Valid @RequestBody request: CreateGroupRequest,
    ): GroupDetailDTO = groupService.createGroup(request)

    @Operation(
        description =
            "The caller's groups. Paged with `page` and `size` (default 20, at most 100). `sort` by `lastActivityAt` or `name`; " +
                "without it, most recent activity comes first.",
    )
    @GetMapping
    fun getGroups(
        @Valid @ParameterObject @ModelAttribute filter: GroupFilterRequest,
        @ParameterObject @PageableDefault(size = 20) pageable: Pageable,
    ): Page<GroupSummaryDTO> = groupService.getGroups(filter, pageable)

    @GetMapping("/{groupId}")
    fun getGroup(
        @PathVariable groupId: UUID,
    ): GroupDetailDTO = groupService.getGroup(groupId)

    @PatchMapping("/{groupId}")
    fun updateGroupInfo(
        @PathVariable groupId: UUID,
        @Valid @RequestBody request: UpdateGroupRequest,
    ): GroupDetailDTO = groupService.updateGroupInfo(groupId, request)

    @PostMapping("/{groupId}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun archiveGroup(
        @PathVariable groupId: UUID,
    ) = groupService.archiveGroup(groupId)

    @PostMapping("/{groupId}/reactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun reactivateGroup(
        @PathVariable groupId: UUID,
    ) = groupService.reactivateGroup(groupId)

    @Operation(
        description =
            "Everyone who was ever in the group, for any active member: active members first, then by the date they joined. " +
                "People who left or were removed are included so that old expenses can show their names. " +
                "For the current members only, keep those whose `status` is `ACTIVE`.",
    )
    @GetMapping("/{groupId}/members")
    fun getGroupMembers(
        @PathVariable groupId: UUID,
    ): List<GroupMemberDTO> = groupService.getGroupMembers(groupId)

    @PatchMapping("/{groupId}/members/{targetUserId}/role")
    fun updateMemberRole(
        @PathVariable groupId: UUID,
        @PathVariable targetUserId: UUID,
        @Valid @RequestBody request: UpdateMemberRoleRequest,
    ): GroupMemberDTO = groupService.updateMemberRole(groupId, targetUserId, request)

    @Operation(
        description =
            "Whether the group's members see the caller's phone number, for the caller's own membership only. It is hidden at " +
                "first, and again for someone who comes back to a group. `PHONE_NUMBER_REQUIRED` when showing it without " +
                "a number on the account. Also possible in an archived group.",
    )
    @PutMapping("/{groupId}/members/me/phone-number")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun showPhoneNumber(
        @PathVariable groupId: UUID,
        @Valid @RequestBody request: ShowPhoneNumberRequest,
    ) = groupService.showPhoneNumber(groupId, request.shown == true)

    @DeleteMapping("/{groupId}/members/{targetUserId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun removeMember(
        @PathVariable groupId: UUID,
        @PathVariable targetUserId: UUID,
    ) = groupService.removeMember(groupId, targetUserId)

    @PostMapping("/{groupId}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun leaveGroup(
        @PathVariable groupId: UUID,
    ) = groupService.leaveGroup(groupId)
}
