package com.devspace.fairshareapi.audit.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditLog
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.repository.AuditLogRepository
import com.devspace.fairshareapi.shared.config.RequestContext
import com.devspace.fairshareapi.shared.security.CurrentUserProvider
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@Component
class AuditLogService(
    private val auditLogRepository: AuditLogRepository,
    private val objectMapper: ObjectMapper,
    private val requestContext: RequestContext,
    private val currentUserProvider: CurrentUserProvider,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    fun log(
        groupId: UUID?,
        action: AuditAction,
        resourceType: AuditResourceType,
        resourceId: UUID,
        beforeState: Any?,
        afterState: Any?,
    ) {
        val actorId = currentUserProvider.getAuthenticatedUserId()
        if (actorId == null) {
            logger.warn("Audit log omitted: No authenticated user found for action {}", action)
            return
        }

        auditLogRepository.save(
            AuditLog(
                actorId = actorId,
                action = action,
                resourceType = resourceType,
                resourceId = resourceId,
                groupId = groupId,
                beforeState = toStateMap(beforeState),
                afterState = toStateMap(afterState),
                ipAddress = requestContext.ipAddress,
            ),
        )
    }

    private fun toStateMap(value: Any?): Map<String, Any>? =
        when (value) {
            null -> {
                null
            }

            is Map<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                value as Map<String, Any>
            }

            is String, is Number, is Boolean, is Enum<*> -> {
                mapOf("value" to value)
            }

            else -> {
                try {
                    objectMapper.convertValue(value, object : TypeReference<Map<String, Any>>() {})
                } catch (e: Exception) {
                    logger.warn("Conversion to audit Map failed: ${e.message}", e)
                    null
                }
            }
        }
}
