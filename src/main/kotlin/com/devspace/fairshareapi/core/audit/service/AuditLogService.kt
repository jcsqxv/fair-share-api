package com.devspace.fairshareapi.core.audit.service

import com.devspace.fairshareapi.core.audit.domain.AuditAction
import com.devspace.fairshareapi.core.audit.domain.AuditLog
import com.devspace.fairshareapi.core.audit.domain.AuditResourceType
import com.devspace.fairshareapi.core.audit.repository.AuditLogRepository
import com.devspace.fairshareapi.core.config.RequestContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.util.*

@Component
class AuditLogService(
    private val auditLogRepository: AuditLogRepository,
    private val objectMapper: ObjectMapper,
    private val requestContext: RequestContext
) {

    private val logger = LoggerFactory.getLogger(this::class.java)

    fun log(
        actorId: UUID,
        groupId: UUID?,
        action: AuditAction,
        resourceType: AuditResourceType,
        resourceId: UUID,
        before: Any?,
        after: Any?
    ) {
        auditLogRepository.save(
            AuditLog(
                actorId = actorId,
                action = action,
                resourceType = resourceType,
                resourceId = resourceId,
                groupId = groupId,
                before = toAuditJson(before),
                after = toAuditJson(after),
                ipAddress = requestContext.ipAddress
            )
        )
    }

    fun toAuditJson(value: Any?): String? = when (value) {
        null -> null
        is String -> value
        else -> try {
            objectMapper.writeValueAsString(value)
        } catch (e: Exception) {
            logger.warn("Conversion to audit JSON failed: ${e.message}", e)
            null
        }
    }

}
