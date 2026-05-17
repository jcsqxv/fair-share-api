package com.devspace.fairshareapi.core.audit

import com.devspace.fairshareapi.core.audit.domain.AuditAction
import com.devspace.fairshareapi.core.audit.domain.AuditLog
import com.devspace.fairshareapi.core.audit.domain.AuditResourceType
import com.devspace.fairshareapi.core.audit.repository.AuditLogRepository
import com.devspace.fairshareapi.core.audit.service.AuditLogService
import com.devspace.fairshareapi.core.config.RequestContext
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import tools.jackson.databind.ObjectMapper
import java.util.*

class AuditLogServiceTest {

    private val auditLogRepository: AuditLogRepository = mock()
    private val objectMapper = ObjectMapper()
    private val requestContext = RequestContext(ipAddress = "192.168.1.1")

    private lateinit var service: AuditLogService

    @BeforeEach
    fun setup() {
        service = AuditLogService(auditLogRepository, objectMapper, requestContext)
    }

    @Test
    fun `log persists audit entry with correct fields`() {
        val actorId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val resourceId = UUID.randomUUID()

        service.log(
            actorId = actorId,
            groupId = groupId,
            action = AuditAction.GROUP_UPDATED,
            resourceType = AuditResourceType.GROUP,
            resourceId = resourceId,
            before = null,
            after = null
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
        val resourceId = UUID.randomUUID()

        service.log(
            actorId = actorId,
            groupId = null,
            action = AuditAction.GROUP_CREATED,
            resourceType = AuditResourceType.GROUP,
            resourceId = resourceId,
            before = null,
            after = null
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())

        assertThat(captor.firstValue.groupId).isNull()
    }

    @Test
    fun `log persists null before and after for creation events`() {
        service.log(
            actorId = UUID.randomUUID(),
            groupId = UUID.randomUUID(),
            action = AuditAction.EXPENSE_CREATED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = UUID.randomUUID(),
            before = null,
            after = null
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())

        assertThat(captor.firstValue.before).isNull()
        assertThat(captor.firstValue.after).isNull()
    }

    @Test
    fun `log serializes before and after to json nodes`() {
        val before = mapOf("name" to "Old Name")
        val after = mapOf("name" to "New Name")

        service.log(
            actorId = UUID.randomUUID(),
            groupId = UUID.randomUUID(),
            action = AuditAction.GROUP_UPDATED,
            resourceType = AuditResourceType.GROUP,
            resourceId = UUID.randomUUID(),
            before = before,
            after = after
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())

        val saved = captor.firstValue
        assertThat(objectMapper.readTree(saved.before).path("name").asString()).isEqualTo("Old Name")
        assertThat(objectMapper.readTree(saved.after).path("name").asString()).isEqualTo("New Name")
    }

    @Test
    fun `log captures ip address from request context`() {
        val contextWithIp = RequestContext(ipAddress = "10.0.0.5")
        val serviceWithIp = AuditLogService(auditLogRepository, objectMapper, contextWithIp)

        serviceWithIp.log(
            actorId = UUID.randomUUID(),
            groupId = UUID.randomUUID(),
            action = AuditAction.MEMBER_JOINED,
            resourceType = AuditResourceType.MEMBER,
            resourceId = UUID.randomUUID(),
            before = null,
            after = null
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())

        assertThat(captor.firstValue.ipAddress).isEqualTo("10.0.0.5")
    }

    @Test
    fun `log handles null ip address gracefully`() {
        val contextWithNoIp = RequestContext(ipAddress = null)
        val serviceWithNoIp = AuditLogService(auditLogRepository, objectMapper, contextWithNoIp)

        serviceWithNoIp.log(
            actorId = UUID.randomUUID(),
            groupId = UUID.randomUUID(),
            action = AuditAction.EXPENSE_DELETED,
            resourceType = AuditResourceType.EXPENSE,
            resourceId = UUID.randomUUID(),
            before = null,
            after = null
        )

        val captor = argumentCaptor<AuditLog>()
        verify(auditLogRepository).save(captor.capture())

        assertThat(captor.firstValue.ipAddress).isNull()
    }
}
