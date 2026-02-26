package com.devspace.fairshareapi.features.groups.repository

import com.devspace.fairshareapi.features.groups.domain.Invitation
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant
import java.util.*

interface InvitationRepository : JpaRepository<Invitation, UUID> {

    @Modifying
    @Query("UPDATE Invitation i SET i.status = 'EXPIRED' WHERE i.status = 'PENDING' AND i.expiresAt <= :now")
    fun expireAllPendingBefore(now: Instant): Int

    @Query(
        """
        SELECT COUNT(*) > 0
        FROM Invitation i
        WHERE i.group.id = :groupId AND i.invitedEmail = :inviteeEmail
        AND i.status = 'PENDING'
    """
    )
    fun existsValidPendingInvitation(groupId: UUID, inviteeEmail: String): Boolean


    @Query("""
        SELECT i FROM Invitation i
        WHERE i.token = :hashedToken AND i.invitedEmail = :inviteeEmail
        AND i.status = 'PENDING' AND i.expiresAt > :now
    """)
    @EntityGraph(attributePaths = ["group"])
    fun findValidPendingInvitation(hashedToken: String, inviteeEmail: String, now: Instant): Invitation?
}
