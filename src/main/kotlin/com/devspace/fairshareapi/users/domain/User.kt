package com.devspace.fairshareapi.users.domain

import com.devspace.fairshareapi.shared.domain.BaseEntity
import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.OneToMany
import jakarta.persistence.Table
import org.hibernate.annotations.DynamicUpdate
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant

/** The name a deleted account shows under. */
const val DELETED_USER_NAME = "Deleted user"

@Entity
@Table(name = "users")
@EntityListeners(AuditingEntityListener::class)
// Only what changed is written, so a request that loaded the person earlier can't bring back a removed phone number
@DynamicUpdate
class User(
    @Column(nullable = false, unique = true, length = 255)
    var email: String,
    @Column(nullable = false, length = 60)
    var displayName: String,
    // Our upload's storage key; responses show a presigned link, never the key
    @Column(length = 255)
    var avatarKey: String? = null,
    // The sign-in provider's picture (https only), shown when there is no upload
    @Column(length = 512)
    var providerAvatarUrl: String? = null,
    @Column(nullable = false, length = 3)
    var defaultCurrency: String = "USD",
    @Column(length = 50)
    var profileLastUpdatedBy: String? = null,
    // Which emails the person gets; in-app notifications are unaffected
    @Column(nullable = false)
    var activityEmails: Boolean = true,
    @Column(nullable = false)
    var reminderEmails: Boolean = true,
    // "+" and digits. Others only see it in groups where the person shows it (GroupMember.phoneNumberShown)
    @Column(length = 16)
    var phoneNumber: String? = null,
    // When the token that brought the current email was issued; empty while it never changed
    var emailFromTokenAt: Instant? = null,
    // Set when the account is deleted and anonymised
    var deletedAt: Instant? = null,
    @OneToMany(mappedBy = "user", cascade = [CascadeType.ALL], orphanRemoval = true)
    val externalIdentities: MutableSet<ExternalIdentity> = mutableSetOf(),
    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),
) : BaseEntity() {
    fun addExternalIdentity(identity: ExternalIdentity) {
        externalIdentities.add(identity)
    }
}
