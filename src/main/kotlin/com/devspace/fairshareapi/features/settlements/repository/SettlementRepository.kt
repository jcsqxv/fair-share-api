package com.devspace.fairshareapi.features.settlements.repository

import com.devspace.fairshareapi.features.settlements.domain.Settlement
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface SettlementRepository : JpaRepository<Settlement, UUID> {
}
