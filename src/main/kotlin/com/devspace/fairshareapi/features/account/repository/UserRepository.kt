package com.devspace.fairshareapi.features.account.repository

import com.devspace.fairshareapi.features.account.domain.User
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface UserRepository : JpaRepository<User, UUID> {
}
