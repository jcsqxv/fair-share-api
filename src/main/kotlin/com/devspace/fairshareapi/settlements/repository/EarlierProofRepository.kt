package com.devspace.fairshareapi.settlements.repository

import com.devspace.fairshareapi.settlements.domain.EarlierProof
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface EarlierProofRepository : JpaRepository<EarlierProof, UUID> {
    fun findAllBySettlementIdOrderBySentAt(settlementId: UUID): List<EarlierProof>
}
