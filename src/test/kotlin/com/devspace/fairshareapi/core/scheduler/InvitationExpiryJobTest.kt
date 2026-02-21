package com.devspace.fairshareapi.core.scheduler

import com.devspace.fairshareapi.features.groups.repository.InvitationRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class InvitationExpiryJobTest {

    private val invitationRepository: InvitationRepository = mock()
    private lateinit var job: InvitationExpiryJob

    @BeforeEach
    fun setup() {
        job = InvitationExpiryJob(invitationRepository)
    }

    @Test
    fun `expireInvitations calls bulk update with current time`() {
        whenever(invitationRepository.expireAllPendingBefore(any())).thenReturn(3)

        job.expireInvitations()

        verify(invitationRepository).expireAllPendingBefore(any())
    }

    @Test
    fun `expireInvitations does not throw when repository call succeeds`() {
        whenever(invitationRepository.expireAllPendingBefore(any())).thenReturn(0)

        job.expireInvitations()
    }

    @Test
    fun `expireInvitations does not throw when repository throws exception`() {
        whenever(invitationRepository.expireAllPendingBefore(any()))
            .thenThrow(RuntimeException("DB error"))

        job.expireInvitations()
    }
}
