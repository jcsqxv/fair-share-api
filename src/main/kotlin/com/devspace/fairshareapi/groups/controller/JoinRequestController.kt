package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.dto.JoinRequestDTO
import com.devspace.fairshareapi.groups.service.JoinRequestService
import io.swagger.v3.oas.annotations.Operation
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** A group's admins deciding who may join. */
@RestController
@RequestMapping("/api/v1/groups/{groupId}/join-requests")
class JoinRequestController(
    private val joinRequestService: JoinRequestService,
) {
    @GetMapping
    fun getPending(
        @PathVariable groupId: UUID,
    ): List<JoinRequestDTO> = joinRequestService.getPending(groupId)

    @Operation(
        description =
            "`409 APPROVAL_GROUP_FULL` when the group has no room, and `409 MEMBER_GROUP_LIMIT_REACHED` when the person is already " +
                "in as many groups as a person can be. The request then stays as it is.",
    )
    @PostMapping("/{requestId}/approve")
    fun approve(
        @PathVariable groupId: UUID,
        @PathVariable requestId: UUID,
    ): JoinRequestDTO = joinRequestService.approve(groupId, requestId)

    @PostMapping("/{requestId}/reject")
    fun reject(
        @PathVariable groupId: UUID,
        @PathVariable requestId: UUID,
    ): JoinRequestDTO = joinRequestService.reject(groupId, requestId)
}
