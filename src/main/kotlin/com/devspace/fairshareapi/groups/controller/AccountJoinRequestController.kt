package com.devspace.fairshareapi.groups.controller

import com.devspace.fairshareapi.groups.dto.JoinRequestDTO
import com.devspace.fairshareapi.groups.service.JoinRequestService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** The signed-in person's own requests to join groups that ask for approval. */
@RestController
@RequestMapping("/api/v1/account/join-requests")
class AccountJoinRequestController(
    private val joinRequestService: JoinRequestService,
) {
    /** Every request the caller has made, of any status, newest first. */
    @GetMapping
    fun getMyJoinRequests(): List<JoinRequestDTO> = joinRequestService.getMine()

    /** Withdraws a request still waiting for an admin; it is kept as CANCELLED, and the person may ask again. */
    @PostMapping("/{requestId}/cancel")
    fun cancelMyJoinRequest(
        @PathVariable requestId: UUID,
    ): JoinRequestDTO = joinRequestService.cancelMine(requestId)
}
