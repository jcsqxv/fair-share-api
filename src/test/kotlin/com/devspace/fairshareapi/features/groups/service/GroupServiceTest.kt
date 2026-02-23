package com.devspace.fairshareapi.features.groups.service

import com.devspace.fairshareapi.core.audit.domain.AuditAction
import com.devspace.fairshareapi.core.audit.domain.AuditResourceType
import com.devspace.fairshareapi.core.audit.service.AuditLogService
import com.devspace.fairshareapi.core.currency.service.ExchangeRateService
import com.devspace.fairshareapi.core.exception.BusinessRuleException
import com.devspace.fairshareapi.features.account.domain.User
import com.devspace.fairshareapi.features.account.service.UserService
import com.devspace.fairshareapi.features.groups.domain.*
import com.devspace.fairshareapi.features.groups.dto.CreateGroupRequest
import com.devspace.fairshareapi.features.groups.repository.GroupRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.*
import java.time.Instant
import java.util.*

class GroupServiceTest {

    private val groupRepository: GroupRepository = mock()
    private val userService: UserService = mock()
    private val exchangeRateService: ExchangeRateService = mock()
    private val groupMemberService: GroupMemberService = mock()
    private val auditLogService: AuditLogService = mock()
    private lateinit var service: GroupService

    private val owner = buildUser()

    @BeforeEach
    fun setup() {
        service = GroupService(groupRepository, userService, exchangeRateService, groupMemberService, auditLogService)
        whenever(userService.getAuthenticatedUser()).thenReturn(owner)
        whenever(groupRepository.existsByInviteCode(any())).thenReturn(false)
    }

    @Test
    fun `createGroup saves group and returns GroupDetailDTO`() {
        val group = buildGroup()
        val groupMember = buildGroupMember(group)
        doNothing().`when`(exchangeRateService).validateCurrencyCode("USD")
        whenever(groupRepository.save(any<Group>())).thenReturn(group)
        whenever(groupMemberService.createGroupMember(any(), any(), any())).thenReturn(groupMember)

        val result = service.createGroup(buildRequest())

        assertThat(result.id).isEqualTo(group.id)
        assertThat(result.name).isEqualTo(group.name)
        assertThat(result.currency).isEqualTo(group.currency)
        assertThat(result.members).hasSize(1)
        assertThat(result.inviteCode).isNotNull()
        verify(groupRepository).save(any())
        verify(groupMemberService).createGroupMember(any(), any(), any())
        verify(auditLogService).log(
            group.createdBy,
            group.id,
            AuditAction.GROUP_CREATED,
            AuditResourceType.GROUP,
            group.id!!,
            null,
            group
        )
    }

    @Test
    fun `createGroup throws BusinessRuleException for unsupported currency`() {
        whenever(exchangeRateService.validateCurrencyCode("XYZ"))
            .thenThrow(BusinessRuleException("Currency not supported"))

        assertThrows<BusinessRuleException> {
            service.createGroup(buildRequest(currency = "XYZ"))
        }
    }

    @Test
    fun `createGroup throws IllegalStateException when invite code generation fails after 5 retries`() {
        whenever(groupRepository.existsByInviteCode(any())).thenReturn(true)

        assertThrows<IllegalStateException> {
            service.createGroup(buildRequest())
        }
    }

    @Test
    fun `createGroup sets caller as ADMIN member`() {
        val group = buildGroup()
        val groupMember = buildGroupMember(group, role = GroupMemberRole.ADMIN)
        doNothing().`when`(exchangeRateService).validateCurrencyCode("USD")
        whenever(groupRepository.save(any<Group>())).thenReturn(group)
        whenever(groupMemberService.createGroupMember(any(), any(), any())).thenReturn(groupMember)

        val result = service.createGroup(buildRequest())

        assertThat(result.members.first().role).isEqualTo(GroupMemberRole.ADMIN)
    }

    @Test
    fun `createGroup includes inviteCode in response`() {
        val group = buildGroup()
        val groupMember = buildGroupMember(group)
        doNothing().`when`(exchangeRateService).validateCurrencyCode("USD")
        whenever(groupRepository.save(any<Group>())).thenReturn(group)
        whenever(groupMemberService.createGroupMember(any(), any(), any())).thenReturn(groupMember)

        val result = service.createGroup(buildRequest())

        assertThat(result.inviteCode).isNotNull()
        assertThat(result.inviteCode).hasSize(6)
    }

    private fun buildRequest(currency: String = "USD") = CreateGroupRequest(
        name = "Test Group",
        description = null,
        currency = currency,
        endDate = null
    )

    private fun buildGroup() = Group(
        id = UUID.randomUUID(),
        name = "Test Group",
        currency = "USD",
        inviteCode = "ABC123",
        inviteLinkToken = "hashed-token",
        createdBy = owner.id!!,
        status = GroupStatus.ACTIVE,
        createdAt = Instant.now(),
        updatedAt = Instant.now()
    )

    private fun buildGroupMember(group: Group, role: GroupMemberRole = GroupMemberRole.ADMIN) = GroupMember(
        id = UUID.randomUUID(),
        group = group,
        userId = owner.id!!,
        role = role,
        status = GroupMemberStatus.ACTIVE,
        joinedAt = Instant.now()
    )

    private fun buildUser() = User(
        id = UUID.randomUUID(),
        email = "test@example.com",
        displayName = "Test User"
    )
}
