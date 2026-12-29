package com.devspace.fairshareapi.groups.domain

import com.devspace.fairshareapi.shared.domain.BaseEntity
import com.devspace.fairshareapi.users.domain.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "group_members")
class GroupMember(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "group_id", nullable = false, updatable = false)
    val group: Group,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    val user: User,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    var role: MemberRole,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    var status: MemberStatus,
    @Column(nullable = false)
    var joinedAt: Instant = Instant.now(),
    var leftAt: Instant? = null,
    // Whether the group's members see the person's phone number. Only read here: PhoneNumberRepository writes it
    @Column(nullable = false, insertable = false, updatable = false)
    val phoneNumberShown: Boolean = false,
) : BaseEntity() {
    /** Makes someone who left active again, always as an ordinary member. */
    fun rejoin() {
        role = MemberRole.MEMBER
        status = MemberStatus.ACTIVE
        joinedAt = Instant.now()
        leftAt = null
    }
}
