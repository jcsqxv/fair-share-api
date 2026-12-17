package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.BaseIntegrationTest
import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.repository.AuditLogRepository
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupInvite
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.InviteCodeDuration
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.repository.GroupInviteRepository
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.shared.security.CurrentUserProvider
import com.devspace.fairshareapi.users.domain.User
import com.devspace.fairshareapi.users.repository.UserRepository
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@SpringBootTest
@Transactional
class GroupInviteActivationIntegrationTest : BaseIntegrationTest() {
    @Autowired
    lateinit var groupInviteService: GroupInviteService

    @Autowired
    lateinit var groupInviteRepository: GroupInviteRepository

    @Autowired
    lateinit var groupRepository: GroupRepository

    @Autowired
    lateinit var groupMemberRepository: GroupMemberRepository

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var auditLogRepository: AuditLogRepository

    @Autowired
    lateinit var entityManager: EntityManager

    @MockitoBean
    lateinit var currentUserProvider: CurrentUserProvider

    private lateinit var admin: User
    private lateinit var group: Group

    private val duration = InviteCodeDuration.ONE_DAY

    @BeforeEach
    fun setup() {
        admin = userRepository.save(User(email = "invite-admin@test.com", displayName = "Admin"))
        group = groupRepository.save(Group(name = "Invite Group", currency = "USD", createdBy = admin))
        groupMemberRepository.save(GroupMember(group = group, user = admin, role = MemberRole.ADMIN, status = MemberStatus.ACTIVE))

        entityManager.flush()
        entityManager.clear()

        whenever(currentUserProvider.getAuthenticatedUserId()).thenReturn(admin.id)
    }

    @Test
    fun `activate replaces an expired active invite with a new one`() {
        val expired = saveInvite(code = "expired-code", expiresAt = Instant.now().minus(1, ChronoUnit.HOURS))

        val before = Instant.now()
        val result = groupInviteService.activate(group.id, duration)

        entityManager.flush()
        entityManager.clear()

        assertNotEquals("expired-code", result.url.substringAfterLast("/"))
        assertTrue(result.active)
        assertTrue(result.effectivelyActive)
        assertTrue(result.expiresAt.isAfter(before))

        val oldRow = groupInviteRepository.findById(expired.id).orElseThrow()
        assertFalse(oldRow.active)

        val activeRows = groupInviteRepository.findAllByGroupId(group.id).filter { it.active && it.duration == duration }
        assertEquals(1, activeRows.size)
        assertEquals(result.url.substringAfterLast("/"), activeRows.single().code)
    }

    @Test
    fun `activate returns the same invite when it has not expired`() {
        saveInvite(code = "still-valid", expiresAt = Instant.now().plus(2, ChronoUnit.HOURS))

        val result = groupInviteService.activate(group.id, duration)

        entityManager.flush()
        entityManager.clear()

        assertEquals("still-valid", result.url.substringAfterLast("/"))
        assertEquals(1, groupInviteRepository.findAllByGroupId(group.id).size)
        assertTrue(auditLogRepository.findAll().none { it.groupId == group.id })
    }

    @Test
    fun `deactivate still succeeds for an expired but active invite`() {
        val expired = saveInvite(code = "expired-code", expiresAt = Instant.now().minus(1, ChronoUnit.HOURS))

        val result = groupInviteService.deactivate(group.id, duration)

        entityManager.flush()
        entityManager.clear()

        assertFalse(result.active)
        assertFalse(groupInviteRepository.findById(expired.id).orElseThrow().active)
    }

    @Test
    fun `activate writes deactivation then creation audit entries for an expired invite`() {
        val expired = saveInvite(code = "expired-code", expiresAt = Instant.now().minus(1, ChronoUnit.HOURS))

        groupInviteService.activate(group.id, duration)

        entityManager.flush()
        entityManager.clear()

        val newInvite = groupInviteRepository.findByGroupIdAndDurationAndActiveTrue(group.id, duration)!!
        val entries = auditLogRepository.findAll().filter { it.groupId == group.id }.sortedBy { it.timestamp }

        assertEquals(listOf(AuditAction.INVITE_DEACTIVATED, AuditAction.INVITE_CREATED), entries.map { it.action })

        val (deactivated, created) = entries
        assertEquals(expired.id, deactivated.resourceId)
        assertEquals(true, deactivated.beforeState?.get("active"))
        assertEquals(false, deactivated.afterState?.get("active"))
        assertEquals(newInvite.id, created.resourceId)

        listOf(deactivated.beforeState, deactivated.afterState, created.afterState).forEach { state ->
            assertFalse(state!!.containsKey("code"))
            assertTrue(state.values.none { it.toString() == "expired-code" || it.toString() == newInvite.code })
        }
    }

    private fun saveInvite(
        code: String,
        expiresAt: Instant,
    ): GroupInvite {
        val invite =
            groupInviteRepository.save(
                GroupInvite(
                    group = group,
                    duration = duration,
                    code = code,
                    expiresAt = expiresAt,
                    active = true,
                    createdBy = admin,
                ),
            )
        entityManager.flush()
        entityManager.clear()
        return invite
    }
}
