package com.devspace.fairshareapi.groups.domain

import com.devspace.fairshareapi.shared.domain.BaseEntity
import com.devspace.fairshareapi.shared.exception.ArchivedGroupException
import com.devspace.fairshareapi.users.domain.User
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EntityListeners
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import org.springframework.data.annotation.CreatedDate
import org.springframework.data.annotation.LastModifiedDate
import org.springframework.data.jpa.domain.support.AuditingEntityListener
import java.time.Instant
import java.time.LocalDate

@Entity
@Table(name = "groups")
@EntityListeners(AuditingEntityListener::class)
class Group(
    @Column(nullable = false, length = 80)
    var name: String,
    @Column(columnDefinition = "TEXT")
    var description: String? = null,
    @Column(nullable = false, length = 3)
    var currency: String,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    var status: GroupStatus = GroupStatus.ACTIVE,
    var endDate: LocalDate? = null,
    // Whether an admin must approve each newcomer (FS-053)
    @Column(nullable = false)
    var joinApprovalRequired: Boolean = false,
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    val createdBy: User,
    @CreatedDate
    @Column(nullable = false, updatable = false)
    var createdAt: Instant = Instant.now(),
    @LastModifiedDate
    @Column(nullable = false)
    var updatedAt: Instant = Instant.now(),
) : BaseEntity() {
    /**
     * The one check every change to a group goes through. Call it only after checking the
     * caller's membership or admin rights, so outsiders can't learn the group's status.
     */
    fun requireNotArchived() {
        if (status == GroupStatus.ARCHIVED) throw ArchivedGroupException(id)
    }
}
