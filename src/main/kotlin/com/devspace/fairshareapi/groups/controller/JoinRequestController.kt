package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.dto.JoinRequestDTO
import com.devspace.fairshareapi.groups.service.JoinRequestService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** A group's admins deciding who may join (FS-053). */
@RestController
@RequestMapping("/api/v1/groups/{groupId}/join-requests")
class JoinRequestController(
    private val joinRequestService: JoinRequestService,
) {
    @GetMapping
    fun getPending(
        @PathVariable groupId: UUID,
    ): List<JoinRequestDTO> = joinRequestService.getPending(groupId)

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
