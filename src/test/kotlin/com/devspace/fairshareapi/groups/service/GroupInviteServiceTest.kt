package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.dto.JoinResult
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.shared.exception.ArchivedGroupException
import com.devspace.fairshareapi.shared.exception.InvalidInviteException
import com.devspace.fairshareapi.shared.exception.InviteNotFoundException
import com.devspace.fairshareapi.shared.exception.MemberAlreadyExistsException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.service.UserService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.nullableArgumentCaptor
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class GroupInviteServiceTest {
    @Mock
    private lateinit var groupInviteRepository: GroupInviteRepository

    @Mock
    private lateinit var groupMemberRepository: GroupMemberRepository

    @Mock
    private lateinit var groupRepository: GroupRepository

    @Mock
    private lateinit var auditLogService: AuditLogService

    @Mock
    private lateinit var userService: UserService

    private lateinit var service: GroupInviteService

    private val frontendUrl = "http://localhost:3000"

    private lateinit var user: User
    private lateinit var adminUser: User
    private lateinit var group: Group
    private lateinit var adminMember: GroupMember
    private lateinit var activeInvite: GroupInvite

    @BeforeEach
    fun setup() {
        service =
            GroupInviteService(
                groupInviteRepository,
                groupMemberRepository,
                groupRepository,
                auditLogService,
                userService,
                ImageUrls(mock()),
                mock(),
                mock(),
                frontendUrl,
            )

        user =
            User(
                email = "user@example.com",
                displayName = "User",
            )

        adminUser =
            User(
                email = "admin@example.com",
                displayName = "Admin",
            )

        group =
            Group(
                name = "Test Group",
                currency = "USD",
                createdBy = adminUser,
            )

        adminMember =
            GroupMember(
                group = group,
                user = adminUser,
                role = MemberRole.ADMIN,
                status = MemberStatus.ACTIVE,
            )

        activeInvite =
            GroupInvite(
                group = group,
                duration = InviteCodeDuration.ONE_DAY,
                code = "test-code",
                expiresAt = Instant.now().plus(24, ChronoUnit.HOURS),
                active = true,
                createdBy = adminUser,
            )
    }

    // --- getInvites ---

    @Test
    fun `getInvites returns list of invites for admin`() {
        whenever(userService.getAuthenticatedUserId()).thenReturn(adminUser.id)
        whenever(groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, adminUser.id, MemberStatus.ACTIVE))
            .thenReturn(adminMember)
        whenever(groupInviteRepository.findAllByGroupIdAndActiveTrueAndExpiresAtAfter(eq(group.id), any()))
            .thenReturn(listOf(activeInvite))

        val result = service.getInvites(group.id)

        assertNotNull(result)
        assertEquals(1, result.links.size)
        assertEquals("$frontendUrl/join/${activeInvite.code}", result.links[0].url)
    }

    @Test
    fun `getInvites throws UnauthorizedException for non-admin`() {
        whenever(userService.getAuthenticatedUserId()).thenReturn(user.id)
        whenever(groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, user.id, MemberStatus.ACTIVE))
            .thenReturn(null)

        assertThrows<UnauthorizedException> {
            service.getInvites(group.id)
        }
    }

    // --- activate ---

    @Test
    fun `activate creates new invite if none exists`() {
        whenever(userService.getAuthenticatedUser()).thenReturn(adminUser)
        whenever(groupRepository.findById(group.id)).thenReturn(Optional.of(group))
        whenever(groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, adminUser.id, MemberStatus.ACTIVE))
            .thenReturn(adminMember)
        whenever(groupInviteRepository.findByGroupIdAndDurationAndActiveTrue(group.id, InviteCodeDuration.ONE_DAY))
            .thenReturn(null)

        whenever(groupInviteRepository.save(any<GroupInvite>())).thenAnswer { it.arguments[0] as GroupInvite }

        val result = service.activate(group.id, InviteCodeDuration.ONE_DAY)

        assertNotNull(result)
        assertTrue(result.active)
        assertEquals(InviteCodeDuration.ONE_DAY, result.duration)
        verify(groupInviteRepository).save(any())
        verify(
            auditLogService,
        ).log(
            eq(group.id),
            eq(com.devspace.fairshareapi.audit.domain.AuditAction.INVITE_CREATED),
            eq(com.devspace.fairshareapi.audit.domain.AuditResourceType.INVITE),
            any(),
            anyOrNull(),
            anyOrNull(),
        )
    }

    @Test
    fun `activate returns existing invite if one is already active`() {
        whenever(userService.getAuthenticatedUser()).thenReturn(adminUser)
        whenever(groupRepository.findById(group.id)).thenReturn(Optional.of(group))
        whenever(groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, adminUser.id, MemberStatus.ACTIVE))
            .thenReturn(adminMember)
        whenever(groupInviteRepository.findByGroupIdAndDurationAndActiveTrue(group.id, InviteCodeDuration.ONE_DAY))
            .thenReturn(activeInvite)

        val result = service.activate(group.id, InviteCodeDuration.ONE_DAY)

        assertNotNull(result)
        assertEquals("$frontendUrl/join/${activeInvite.code}", result.url)
        verify(groupInviteRepository, never()).save(any())
    }

    @Test
    fun `activate throws ArchivedGroupException if group archived`() {
        group.status = GroupStatus.ARCHIVED
        whenever(userService.getAuthenticatedUser()).thenReturn(adminUser)
        whenever(groupRepository.findById(group.id)).thenReturn(Optional.of(group))
        whenever(groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, adminUser.id, MemberStatus.ACTIVE))
            .thenReturn(adminMember)

        assertThrows<ArchivedGroupException> {
            service.activate(group.id, InviteCodeDuration.ONE_DAY)
        }
    }

    // --- deactivate ---

    @Test
    fun `deactivate successfully deactivates active invite`() {
        whenever(userService.getAuthenticatedUserId()).thenReturn(adminUser.id)
        whenever(groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, adminUser.id, MemberStatus.ACTIVE))
            .thenReturn(adminMember)
        whenever(groupInviteRepository.findByGroupIdAndDurationAndActiveTrue(group.id, InviteCodeDuration.ONE_DAY))
            .thenReturn(activeInvite)
        whenever(groupInviteRepository.save(any<GroupInvite>())).thenAnswer { it.arguments[0] as GroupInvite }

        val result = service.deactivate(group.id, InviteCodeDuration.ONE_DAY)

        assertFalse(result.active)
        assertFalse(activeInvite.active)
        verify(groupInviteRepository).save(activeInvite)
        verify(
            auditLogService,
        ).log(
            eq(group.id),
            eq(com.devspace.fairshareapi.audit.domain.AuditAction.INVITE_DEACTIVATED),
            eq(com.devspace.fairshareapi.audit.domain.AuditResourceType.INVITE),
            any(),
            anyOrNull(),
            anyOrNull(),
        )
    }

    @Test
    fun `activate does not write the invite code to the audit log`() {
        whenever(userService.getAuthenticatedUser()).thenReturn(adminUser)
        whenever(groupRepository.findById(group.id)).thenReturn(Optional.of(group))
        whenever(groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, adminUser.id, MemberStatus.ACTIVE))
            .thenReturn(adminMember)
        whenever(groupInviteRepository.findByGroupIdAndDurationAndActiveTrue(group.id, InviteCodeDuration.ONE_DAY))
            .thenReturn(null)
        whenever(groupInviteRepository.save(any<GroupInvite>())).thenAnswer { it.arguments[0] as GroupInvite }

        val result = service.activate(group.id, InviteCodeDuration.ONE_DAY)
        val code = result.url.substringAfterLast("/")

        val before = nullableArgumentCaptor<Any>()
        val after = nullableArgumentCaptor<Any>()
        verify(auditLogService).log(
            eq(group.id),
            eq(com.devspace.fairshareapi.audit.domain.AuditAction.INVITE_CREATED),
            eq(com.devspace.fairshareapi.audit.domain.AuditResourceType.INVITE),
            any(),
            before.capture(),
            after.capture(),
        )
        assertEquals(null, before.firstValue)
        assertStateHasNoCode(after.firstValue, code)
    }

    @Test
    fun `deactivate does not write the invite code to the audit log`() {
        whenever(userService.getAuthenticatedUserId()).thenReturn(adminUser.id)
        whenever(groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, adminUser.id, MemberStatus.ACTIVE))
            .thenReturn(adminMember)
        whenever(groupInviteRepository.findByGroupIdAndDurationAndActiveTrue(group.id, InviteCodeDuration.ONE_DAY))
            .thenReturn(activeInvite)
        whenever(groupInviteRepository.save(any<GroupInvite>())).thenAnswer { it.arguments[0] as GroupInvite }

        service.deactivate(group.id, InviteCodeDuration.ONE_DAY)

        val before = nullableArgumentCaptor<Any>()
        val after = nullableArgumentCaptor<Any>()
        verify(auditLogService).log(
            eq(group.id),
            eq(com.devspace.fairshareapi.audit.domain.AuditAction.INVITE_DEACTIVATED),
            eq(com.devspace.fairshareapi.audit.domain.AuditResourceType.INVITE),
            eq(activeInvite.id),
            before.capture(),
            after.capture(),
        )
        assertStateHasNoCode(before.firstValue, activeInvite.code)
        assertStateHasNoCode(after.firstValue, activeInvite.code)
    }

    private fun assertStateHasNoCode(
        state: Any?,
        code: String,
    ) {
        val map = state as Map<*, *>
        assertEquals(true, map.containsKey("id"), "snapshot should still identify the invite")
        assertFalse(map.containsKey("code"), "snapshot must not contain the invite code")
        assertFalse(map.values.any { it?.toString()?.contains(code) == true }, "snapshot must not contain the code value")
    }

    @Test
    fun `deactivate throws InviteNotFoundException if no active invite`() {
        whenever(userService.getAuthenticatedUserId()).thenReturn(adminUser.id)
        whenever(groupMemberRepository.findByGroupIdAndUserIdAndStatus(group.id, adminUser.id, MemberStatus.ACTIVE))
            .thenReturn(adminMember)
        whenever(groupInviteRepository.findByGroupIdAndDurationAndActiveTrue(group.id, InviteCodeDuration.ONE_DAY))
            .thenReturn(null)

        assertThrows<InviteNotFoundException> {
            service.deactivate(group.id, InviteCodeDuration.ONE_DAY)
        }
    }

    // --- join ---

    @Test
    fun `join successfully adds user to group and increments use count`() {
        whenever(userService.getAuthenticatedUser()).thenReturn(user)
        whenever(groupInviteRepository.findByCodeAndActiveTrue("test-code")).thenReturn(activeInvite)

        whenever(groupMemberRepository.findAllWithUserByGroupIdAndStatus(group.id, MemberStatus.ACTIVE))
            .thenReturn(listOf(adminMember))

        whenever(groupMemberRepository.save(any<GroupMember>())).thenAnswer { it.arguments[0] as GroupMember }
        whenever(groupInviteRepository.save(any<GroupInvite>())).thenAnswer { it.arguments[0] as GroupInvite }

        val initialUseCount = activeInvite.useCount
        val result = (service.join("test-code") as JoinResult.Joined).group

        assertNotNull(result)
        assertEquals(group.id, result.id)
        assertEquals(initialUseCount + 1, activeInvite.useCount)
        verify(groupMemberRepository).save(any())
        verify(groupInviteRepository).save(activeInvite)
        verify(
            auditLogService,
        ).log(
            eq(group.id),
            eq(com.devspace.fairshareapi.audit.domain.AuditAction.MEMBER_JOINED),
            eq(com.devspace.fairshareapi.audit.domain.AuditResourceType.INVITE),
            any(),
            anyOrNull(),
            anyOrNull(),
        )
    }

    @Test
    fun `join throws InviteNotFoundException if code does not exist`() {
        whenever(userService.getAuthenticatedUser()).thenReturn(user)
        whenever(groupInviteRepository.findByCodeAndActiveTrue("bad-code")).thenReturn(null)

        assertThrows<InviteNotFoundException> {
            service.join("bad-code")
        }
    }

    @Test
    fun `join throws InvalidInviteException if invite is expired`() {
        activeInvite.expiresAt = Instant.now().minus(1, ChronoUnit.HOURS)
        whenever(userService.getAuthenticatedUser()).thenReturn(user)
        whenever(groupInviteRepository.findByCodeAndActiveTrue("test-code")).thenReturn(activeInvite)

        assertThrows<InvalidInviteException> {
            service.join("test-code")
        }
    }

    @Test
    fun `join throws MemberAlreadyExistsException if user is already in group`() {
        whenever(userService.getAuthenticatedUser()).thenReturn(user)
        whenever(groupInviteRepository.findByCodeAndActiveTrue("test-code")).thenReturn(activeInvite)

        val existingMember =
            GroupMember(group = group, user = user, role = MemberRole.MEMBER, status = MemberStatus.ACTIVE)
        whenever(groupMemberRepository.findAllWithUserByGroupIdAndStatus(group.id, MemberStatus.ACTIVE))
            .thenReturn(listOf(adminMember, existingMember))

        assertThrows<MemberAlreadyExistsException> {
            service.join("test-code")
        }
    }
}
