package com.devspace.fairshareapi.users.domain

import com.devspace.fairshareapi.shared.UUIDv7
import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.Id
import jakarta.persistence.OneToMany
import jakarta.persistence.Table
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "users")
@EntityListeners(AuditingEntityListener::class)
class User(
    @Id
    @Column(nullable = false, updatable = false)
    val id: UUID = UUIDv7.randomUUID(),
    @Column(nullable = false, unique = true, length = 255)
    var email: String,
    @Column(nullable = false, length = 60)
    var displayName: String,
    @Column(length = 255)
    var avatarUrl: String? = null,
    @Column(nullable = false, length = 3)
    var defaultCurrency: String = "USD",
    @Column(length = 50)
    var profileLastUpdatedBy: String? = null,
    @OneToMany(mappedBy = "user", cascade = [CascadeType.ALL], orphanRemoval = true)
    val externalIdentities: MutableSet<ExternalIdentity> = mutableSetOf(),
    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),
) {
    fun addExternalIdentity(identity: ExternalIdentity) {
        externalIdentities.add(identity)
    }
}
