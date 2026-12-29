package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import java.util.UUID

class GroupLimitsTest {
    private val repository = mock<GroupMemberRepository>()

    @Test
    fun `0 means no limit`() {
        val limits = GroupLimits(repository, 0, 0)

        assertFalse(limits.isFull(UUID.randomUUID()))
        limits.requireMayJoin(UUID.randomUUID(), UUID.randomUUID())
        limits.requireMayApprove(UUID.randomUUID(), UUID.randomUUID(), "Jude")
        assertNull(limits.memberLimit)
        assertNull(limits.groupLimit)
        verifyNoInteractions(repository)
    }

    @Test
    fun `a limit that is set can be read`() {
        val limits = GroupLimits(repository, 30, 50)

        assertEquals(30, limits.memberLimit)
        assertEquals(50, limits.groupLimit)
    }

    @Test
    fun `a negative limit is refused at startup`() {
        assertThrows<IllegalArgumentException> { GroupLimits(repository, -1, 50) }
        assertThrows<IllegalArgumentException> { GroupLimits(repository, 30, -1) }
    }
}
