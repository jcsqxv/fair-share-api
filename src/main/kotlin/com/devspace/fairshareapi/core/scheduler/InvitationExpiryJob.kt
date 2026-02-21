package com.devspace.fairshareapi.core.scheduler

import com.devspace.fairshareapi.features.groups.repository.InvitationRepository
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Component
class InvitationExpiryJob(
    private val invitationRepository: InvitationRepository
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @Scheduled(cron = $$"${app.scheduler.invitation-expiry.cron}")
    @SchedulerLock(name = "invitationExpiryJob", lockAtMostFor = "PT55M")
    @Transactional
    fun expireInvitations() {
        val now = Instant.now()
        try {
            val expired = invitationRepository.expireAllPendingBefore(now)
            logger.debug("Expired invitations: $expired")
        } catch (ex: Exception) {
            logger.error("Invitation Expiry Job Exception: ${ex.message}", ex)
        }
    }
}
