package com.devspace.fairshareapi.audit.controller

import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.dto.AuditLogDTO
import com.devspace.fairshareapi.audit.service.GroupAuditLogService
import org.springdoc.core.annotations.ParameterObject
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.web.PageableDefault
import org.springframework.web.bind.annotation.GetMapping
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
    @GetMapping
    fun getAuditLogs(
        @PathVariable groupId: UUID,
        @RequestParam(required = false) resourceType: AuditResourceType?,
        @ParameterObject @PageableDefault(size = 20, sort = ["timestamp"], direction = Sort.Direction.DESC) pageable: Pageable,
    ): Page<AuditLogDTO> = groupAuditLogService.getAuditLogs(groupId, resourceType, pageable)
}
