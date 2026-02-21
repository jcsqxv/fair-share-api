package com.devspace.fairshareapi.core.scheduler

import com.devspace.fairshareapi.features.groups.domain.GroupMemberStatus
import com.devspace.fairshareapi.features.groups.repository.GroupMemberRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class BalanceReminderJobTest {

    private val groupMemberRepository: GroupMemberRepository = mock()
    private lateinit var job: BalanceReminderJob

    @BeforeEach
    fun setup() {
        job = BalanceReminderJob(groupMemberRepository)
    }

    @Test
    fun `sendBalanceReminders fetches active group members`() { // Update test when method stub is implemented
        whenever(groupMemberRepository.findAllByStatus(GroupMemberStatus.ACTIVE)).thenReturn(emptyList())

        job.sendBalanceReminders()

        verify(groupMemberRepository).findAllByStatus(GroupMemberStatus.ACTIVE)
    }

    @Test
    fun `sendBalanceReminders does not throw when repository throws exception`() {
        whenever(groupMemberRepository.findAllByStatus(GroupMemberStatus.ACTIVE))
            .thenThrow(RuntimeException("DB error"))

        job.sendBalanceReminders()
    }

    @Test
    fun `sendBalanceReminders does not throw when active members list is empty`() {
        whenever(groupMemberRepository.findAllByStatus(GroupMemberStatus.ACTIVE)).thenReturn(emptyList())

        job.sendBalanceReminders()
    }
}
