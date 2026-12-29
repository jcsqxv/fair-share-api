package com.devspace.fairshareapi.audit.controller

import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.dto.AuditLogDTO
import com.devspace.fairshareapi.audit.service.GroupAuditLogService
import com.devspace.fairshareapi.shared.SearchRequest
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import jakarta.validation.Valid
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.web.PageableDefault
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/groups/{groupId}/audit-logs")
class AuditLogController(
    private val groupAuditLogService: GroupAuditLogService,
) {
    @Operation(
        description =
            "The group's activity, for its active members. Only admins see invite links and requests to join; for others those " +
                "aren't counted or found either, and whoever joined is shown as having done so themself, also when an admin let " +
                "them in. `q` looks in the name of whoever did it, and in the title of the expense it was about.",
    )
    @GetMapping
    fun getAuditLogs(
        @PathVariable groupId: UUID,
        @RequestParam(required = false) resourceType: AuditResourceType?,
        @Parameter(description = "Only what this person did.") @RequestParam(required = false) actorId: UUID?,
        @Valid @ParameterObject @ModelAttribute search: SearchRequest,
        @ParameterObject @PageableDefault(size = 20, sort = ["timestamp"], direction = Sort.Direction.DESC) pageable: Pageable,
    ): Page<AuditLogDTO> = groupAuditLogService.getAuditLogs(groupId, resourceType, actorId, search.q, pageable)
}
