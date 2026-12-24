package com.devspace.fairshareapi.audit.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditLog
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.repository.AuditLogRepository
import com.devspace.fairshareapi.shared.config.RequestContext
import com.devspace.fairshareapi.shared.security.CurrentUserProvider
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.support.ScopeNotActiveException
import tools.jackson.databind.ObjectMapper
import java.util.UUID

class AuditLogServiceTest {
    private val auditLogRepository: AuditLogRepository = mock()
    private val currentUserProvider: CurrentUserProvider = mock()
    private val objectMapper = ObjectMapper()
    private val requestContext = RequestContext(ipAddress = "192.168.1.1")

    private lateinit var service: AuditLogService

    @BeforeEach
    fun setup() {
        service = AuditLogService(auditLogRepository, objectMapper, requestContext, currentUserProvider)
    }

    @Test
    fun `log persists audit entry with correct fields`() {
        val actorId = UUID.randomUUID()
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(actorId)
        val groupId = UUID.randomUUID()
        val resourceId = UUID.randomUUID()

        service.log(
            groupId = groupId,
            action = AuditAction.GROUP_UPDATED,
            resourceType = AuditResourceType.GROUP,
            resourceId = resourceId,
            beforeState = null,
            afterState = null,
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())

        val saved = captor.firstValue
        assertThat(saved.actorId).isEqualTo(actorId)
        assertThat(saved.groupId).isEqualTo(groupId)
        assertThat(saved.action).isEqualTo(AuditAction.GROUP_UPDATED)
        assertThat(saved.resourceType).isEqualTo(AuditResourceType.GROUP)
        assertThat(saved.resourceId).isEqualTo(resourceId)
        assertThat(saved.ipAddress).isEqualTo("192.168.1.1")
    }

    @Test
    fun `log persists entry with null groupId`() {
        val actorId = UUID.randomUUID()
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(actorId)
        val resourceId = UUID.randomUUID()

        service.log(
            groupId = null,
            action = AuditAction.GROUP_CREATED,
            resourceType = AuditResourceType.GROUP,
            resourceId = resourceId,
            beforeState = null,
            afterState = null,
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())

        assertThat(captor.firstValue.groupId).isNull()
    }

    @Test
    fun `log persists null before and after for creation events`() {
        val actorId = UUID.randomUUID()
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(actorId)

        service.log(
            groupId = UUID.randomUUID(),
            action = AuditAction.EXPENSE_CREATED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = UUID.randomUUID(),
            beforeState = null,
            afterState = null,
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())

        assertThat(captor.firstValue.beforeState).isNull()
        assertThat(captor.firstValue.afterState).isNull()
    }

    @Test
    fun `log serializes before and after to json nodes`() {
        val actorId = UUID.randomUUID()
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(actorId)

        val beforeState = mapOf("name" to "Old Name")
        val afterState = mapOf("name" to "New Name")

        service.log(
            groupId = UUID.randomUUID(),
            action = AuditAction.GROUP_UPDATED,
            resourceType = AuditResourceType.GROUP,
            resourceId = UUID.randomUUID(),
            beforeState = beforeState,
            afterState = afterState,
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())

        val saved = captor.firstValue
        assertThat(saved.beforeState?.get("name")).isEqualTo("Old Name")
        assertThat(saved.afterState?.get("name")).isEqualTo("New Name")
    }

    @Test
    fun `log captures ip address from request context`() {
        val actorId = UUID.randomUUID()
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(actorId)
        val contextWithIp = RequestContext(ipAddress = "10.0.0.5")
        val serviceWithIp = AuditLogService(auditLogRepository, objectMapper, contextWithIp, currentUserProvider)

        serviceWithIp.log(
            groupId = UUID.randomUUID(),
            action = AuditAction.MEMBER_JOINED,
            resourceType = AuditResourceType.MEMBER,
            resourceId = UUID.randomUUID(),
            beforeState = null,
            afterState = null,
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())

        assertThat(captor.firstValue.ipAddress).isEqualTo("10.0.0.5")
    }

    @Test
    fun `log handles null ip address gracefully`() {
        val actorId = UUID.randomUUID()
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(actorId)
        val contextWithNoIp = RequestContext(ipAddress = null)
        val serviceWithNoIp = AuditLogService(auditLogRepository, objectMapper, contextWithNoIp, currentUserProvider)

        serviceWithNoIp.log(
            groupId = UUID.randomUUID(),
            action = AuditAction.EXPENSE_DELETED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = UUID.randomUUID(),
            beforeState = null,
            afterState = null,
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())

        assertThat(captor.firstValue.ipAddress).isNull()
    }

    @Test
    fun `an explicit actor is recorded when no one is logged in, as for the daily job`() {
        val actorId = UUID.randomUUID()
        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(null)

        service.log(
            groupId = UUID.randomUUID(),
            action = AuditAction.EXPENSE_CREATED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = UUID.randomUUID(),
            beforeState = null,
            afterState = null,
            actorId = actorId,
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())
        assertThat(captor.firstValue.actorId).isEqualTo(actorId)
        verify(currentUserProvider, never()).getAuthenticatedUserId()
    }

    @Test
    fun `outside a request the ip address is left empty`() {
        val outsideRequest: RequestContext = mock()
        whenever(outsideRequest.ipAddress).thenThrow(ScopeNotActiveException("requestContext", "request", IllegalStateException()))
        val jobService = AuditLogService(auditLogRepository, objectMapper, outsideRequest, currentUserProvider)

        jobService.log(
            groupId = UUID.randomUUID(),
            action = AuditAction.EXPENSE_CREATED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = UUID.randomUUID(),
            beforeState = null,
            afterState = null,
            actorId = UUID.randomUUID(),
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())
        assertThat(captor.firstValue.ipAddress).isNull()
    }
}
