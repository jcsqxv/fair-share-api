package com.devspace.fairshareapi.settlements.repository

import com.devspace.fairshareapi.settlements.domain.Settlement
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface SettlementRepository : JpaRepository<Settlement, UUID>
