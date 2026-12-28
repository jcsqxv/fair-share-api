package com.devspace.fairshareapi.audit.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditLog
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.repository.AuditLogRepository
import com.devspace.fairshareapi.shared.config.RequestContext
import com.devspace.fairshareapi.shared.security.CurrentUserProvider
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.support.ScopeNotActiveException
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

    /** Records [action] by the logged-in user; skipped when no one is logged in. */
    fun log(
        groupId: UUID?,
        action: AuditAction,
        resourceType: AuditResourceType,
        resourceId: UUID,
        beforeState: Any?,
        afterState: Any?,
    ) = log(groupId, action, resourceType, resourceId, beforeState, afterState, actorId = null)

    /** Records [action] by [actorId], or by the logged-in user when it is null; skipped when there is neither. */
    fun log(
        groupId: UUID?,
        action: AuditAction,
        resourceType: AuditResourceType,
        resourceId: UUID,
        beforeState: Any?,
        afterState: Any?,
        actorId: UUID?,
    ) {
        val actor = actorId ?: currentUserProvider.getAuthenticatedUserId()
        if (actor == null) {
            logger.warn("Audit log omitted: No authenticated user found for action {}", action)
            return
        }

        auditLogRepository.save(
            AuditLog(
                actorId = actor,
                action = action,
                resourceType = resourceType,
                resourceId = resourceId,
                groupId = groupId,
                beforeState = toStateMap(beforeState),
                afterState = toStateMap(afterState),
                ipAddress = ipAddress(),
            ),
        )
    }

    // The request's address; a scheduled job runs outside any request, and has none
    private fun ipAddress(): String? =
        try {
            requestContext.ipAddress
        } catch (_: ScopeNotActiveException) {
            null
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
                    // The message can quote what is being saved, such as a title or a note
                    logger.warn("Could not write a {} into the audit log: {}", value.javaClass.simpleName, e.javaClass.simpleName)
                    null
                }
            }
        }
}
