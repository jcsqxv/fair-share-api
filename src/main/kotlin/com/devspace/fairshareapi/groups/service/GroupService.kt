package com.devspace.fairshareapi.groups.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.currencies.service.ExchangeRateService
import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.domain.Group
import com.devspace.fairshareapi.groups.domain.GroupMember
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.domain.MemberRole
import com.devspace.fairshareapi.groups.domain.MemberStatus
import com.devspace.fairshareapi.groups.dto.CreateGroupRequest
import com.devspace.fairshareapi.groups.dto.GroupBalance
import com.devspace.fairshareapi.groups.dto.GroupDetailDTO
import com.devspace.fairshareapi.groups.dto.GroupFilterRequest
import com.devspace.fairshareapi.groups.dto.GroupMemberDTO
import com.devspace.fairshareapi.groups.dto.GroupSummaryDTO
import com.devspace.fairshareapi.groups.dto.UpdateGroupRequest
import com.devspace.fairshareapi.groups.dto.UpdateMemberRoleRequest
import com.devspace.fairshareapi.groups.dto.toDTO
import com.devspace.fairshareapi.groups.dto.toDetailDTO
import com.devspace.fairshareapi.groups.dto.toListDTO
import com.devspace.fairshareapi.groups.repository.GroupListQueries
import com.devspace.fairshareapi.groups.repository.GroupListRow
import com.devspace.fairshareapi.groups.repository.GroupMemberRepository
import com.devspace.fairshareapi.groups.repository.GroupRepository
import com.devspace.fairshareapi.groups.repository.GroupSearch
import com.devspace.fairshareapi.groups.repository.GroupStanding
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import com.devspace.fairshareapi.settlements.repository.SettlementRepository
import com.devspace.fairshareapi.shared.PageableSanitizer
import com.devspace.fairshareapi.shared.SearchPattern
import com.devspace.fairshareapi.shared.exception.AccountDeletionBlockedException
import com.devspace.fairshareapi.shared.exception.BadRequestException
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.DeletionBlocker
import com.devspace.fairshareapi.shared.exception.GroupNotFoundException
import com.devspace.fairshareapi.shared.exception.PendingSettlementsException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.exception.UnsettledBalanceException
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.repository.PhoneNumberRepository
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.support.PageableExecutionUtils
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

@Service
class GroupService(
    private val groupRepository: GroupRepository,
    private val groupMemberRepository: GroupMemberRepository,
    private val userService: UserService,
    private val exchangeRateService: ExchangeRateService,
    private val auditLogService: AuditLogService,
    private val balanceService: BalanceService,
    private val notificationService: NotificationService,
    private val imageUrls: ImageUrls,
    private val groupListQueries: GroupListQueries,
    private val settlementRepository: SettlementRepository,
    private val phoneNumberRepository: PhoneNumberRepository,
    private val groupLimits: GroupLimits,
) {
    @Transactional
    fun createGroup(request: CreateGroupRequest): GroupDetailDTO {
        val normalizedCurrency = request.currency.trim().uppercase()
        exchangeRateService.validateCurrencyCode(normalizedCurrency)

        // Locked until the group is made, so two made at once can't both pass the limit
        val user = userService.internalLockAuthenticatedUser()
        groupLimits.requireAnotherGroup(user.id)

        val group =
            groupRepository.save(
                Group(
                    name = request.name.trim(),
                    description = request.description?.trim(),
                    currency = normalizedCurrency,
                    createdBy = user,
                    endDate = request.endDate,
                ),
            )

        val member =
            groupMemberRepository.save(
                GroupMember(
                    group = group,
                    user = user,
                    role = MemberRole.ADMIN,
                    status = MemberStatus.ACTIVE,
                ),
            )

        auditLog(group, AuditAction.GROUP_CREATED, null, group.toSnapshot())
        return group.toDetailDTO(listOf(member), user.id, imageUrls, groupLimits.memberLimit)
    }

    @Transactional(readOnly = true)
    fun getGroups(
        filter: GroupFilterRequest,
        pageable: Pageable,
    ): Page<GroupSummaryDTO> {
        val userId = userService.getAuthenticatedUserId()
        val page =
            PageableSanitizer.sanitize(
                if (pageable.sort.isSorted) pageable else PageRequest.of(pageable.pageNumber, pageable.pageSize, MOST_RECENT_FIRST),
                allowedSorts = GroupListQueries.SORTS,
                maxPageSize = MAX_PAGE_SIZE,
                tiebreakerColumn = GroupListQueries.TIEBREAKER,
            )
        val search = GroupSearch(userId, SearchPattern.containing(filter.q), filter.status)
        if (!filter.balance.isNullOrEmpty()) return getGroupsByBalance(search, filter.balance.toSet(), page)

        // At most three queries however many groups: the page, its total (skipped when the page holds them all) and the caller's balance in each group on it
        val rows = groupListQueries.findPage(search, page)
        val balances = balanceService.deriveCallerBalances(userId, rows.map { it.id })
        return PageableExecutionUtils.getPage(rows.toDTOs(balances), page) { groupListQueries.count(search) }
    }

    /** Balances aren't stored, so this works out the caller's in every group the search finds, then reads the page. Always three queries. */
    private fun getGroupsByBalance(
        search: GroupSearch,
        wanted: Set<GroupBalance>,
        page: Pageable,
    ): Page<GroupSummaryDTO> {
        val found = groupListQueries.findIds(search)
        val balances = balanceService.deriveCallerBalances(search.userId, found)
        val matching = found.filter { GroupBalance.of(balances[it] ?: 0L) in wanted }
        if (matching.isEmpty()) return PageImpl(emptyList(), page, 0)

        val rows = groupListQueries.findPage(search, page, among = matching)
        return PageImpl(rows.toDTOs(balances), page, matching.size.toLong())
    }

    private fun List<GroupListRow>.toDTOs(balances: Map<UUID, Long>) = map { it.toDTO(yourBalance = balances[it.id] ?: 0L, imageUrls) }

    @Transactional(readOnly = true)
    fun getGroup(groupId: UUID): GroupDetailDTO {
        val userId = userService.getAuthenticatedUserId()
        val members = groupMemberRepository.findAllWithUserByGroupIdSorted(groupId)

        if (members.none { it.user.id == userId && it.status == MemberStatus.ACTIVE }) {
            throw UnauthorizedException("You do not have access to view this group.")
        }

        val group = groupRepository.findByIdWithCreatedBy(groupId) ?: throw GroupNotFoundException(groupId)
        return group.toDetailDTO(members, userId, imageUrls, groupLimits.memberLimit)
    }

    @Transactional
    fun updateGroupInfo(
        groupId: UUID,
        request: UpdateGroupRequest,
    ): GroupDetailDTO {
        val userId = userService.getAuthenticatedUserId()

        if (request.name == null && request.description == null && request.endDate == null && request.joinApprovalRequired == null) {
            return getGroup(groupId)
        }

        val members = groupMemberRepository.findAllWithUserByGroupIdSorted(groupId)
        validateAdminFromMembers(members.filter { it.status == MemberStatus.ACTIVE }, userId)
        val group = groupRepository.findByIdWithCreatedBy(groupId) ?: throw GroupNotFoundException(groupId)
        group.requireNotArchived()

        val beforeSnapshot = group.toSnapshot()

        request.name?.let { group.name = it.trim() }
        request.description?.let { group.description = it.trim() }
        request.endDate?.let { group.endDate = it }
        request.joinApprovalRequired?.let { group.joinApprovalRequired = it }

        val updatedGroup = groupRepository.save(group)
        auditLog(group, AuditAction.GROUP_UPDATED, beforeSnapshot, updatedGroup.toSnapshot())

        return updatedGroup.toDetailDTO(members, userId, imageUrls, groupLimits.memberLimit)
    }

    @Transactional
    fun archiveGroup(groupId: UUID) {
        updateGroupStatus(groupId, GroupStatus.ACTIVE, GroupStatus.ARCHIVED, AuditAction.GROUP_ARCHIVED)
    }

    @Transactional
    fun reactivateGroup(groupId: UUID) {
        updateGroupStatus(groupId, GroupStatus.ARCHIVED, GroupStatus.ACTIVE, AuditAction.GROUP_REACTIVATED)
    }

    @Transactional(readOnly = true)
    fun getGroupMembers(groupId: UUID): List<GroupMemberDTO> {
        val userId = userService.getAuthenticatedUserId()

        val allMembers = groupMemberRepository.findAllWithUserByGroupIdSorted(groupId)

        val isActiveMember = allMembers.any { it.user.id == userId && it.status == MemberStatus.ACTIVE }
        if (!isActiveMember) {
            throw UnauthorizedException("You are not an active member of this group.")
        }

        return allMembers.map { it.toListDTO(imageUrls, userId) }
    }

    /**
     * Shows the caller's phone number to the group, or hides it. The person's own choice, not a change to the group:
     * it isn't in the activity, and an archived group doesn't stop it. The account stays locked meanwhile, so the
     * number can't be removed at the same moment and a later one be shown unasked.
     */
    @Transactional
    fun showPhoneNumber(
        groupId: UUID,
        shown: Boolean,
    ) {
        val userId = userService.internalLockAuthenticatedUser().id
        if (!isActiveMember(groupId, userId)) throw UnauthorizedException("You are not an active member of this group.")
        if (shown && !phoneNumberRepository.hasNumber(userId)) {
            throw BadRequestException("PHONE_NUMBER_REQUIRED", "Add a phone number to your account first.")
        }
        // They may have left since the check
        if (!phoneNumberRepository.setShown(groupId, userId, shown)) {
            throw UnauthorizedException("You are not an active member of this group.")
        }
    }

    @Transactional
    fun updateMemberRole(
        groupId: UUID,
        targetUserId: UUID,
        request: UpdateMemberRoleRequest,
    ): GroupMemberDTO {
        val callerId = userService.getAuthenticatedUserId()

        // 1. Validate caller is an active ADMIN, and only then lock the group and check its status
        validateAdminAccess(groupId, callerId)
        internalLockGroup(groupId).requireNotArchived()

        // 2. Check the caller again on the state after the lock, then the target
        val activeMembers = internalGetActiveGroupMembers(groupId)
        validateAdminFromMembers(activeMembers, callerId)
        val targetMember = getTargetMember(activeMembers, targetUserId)

        if (targetMember.role == request.role) {
            return targetMember.toDTO(imageUrls)
        }

        // 3. Block demoting the last admin
        if (targetMember.role == MemberRole.ADMIN && request.role == MemberRole.MEMBER) {
            val adminCount = activeMembers.count { it.role == MemberRole.ADMIN }
            if (adminCount <= 1) {
                throw BusinessRuleException("Cannot demote the last admin of the group.")
            }
        }

        val beforeSnapshot = mapOf("role" to targetMember.role.name)
        targetMember.role = request.role
        val updatedMember = groupMemberRepository.save(targetMember)

        auditLogService.log(
            groupId = groupId,
            action = AuditAction.MEMBER_ROLE_CHANGED,
            resourceType = AuditResourceType.MEMBER,
            resourceId = targetMember.user.id,
            beforeState = beforeSnapshot,
            afterState = mapOf("role" to updatedMember.role.name),
        )

        return updatedMember.toDTO(imageUrls)
    }

    @Transactional
    fun removeMember(
        groupId: UUID,
        targetUserId: UUID,
    ) {
        val callerId = userService.getAuthenticatedUserId()

        // 1. Validate caller is an active ADMIN, and only then lock the group and check its status
        validateAdminAccess(groupId, callerId)
        val group = internalLockGroup(groupId).apply { requireNotArchived() }

        // 2. Check the caller again on the state after the lock, then the target
        val activeMembers = internalGetActiveGroupMembers(groupId)
        validateAdminFromMembers(activeMembers, callerId)
        val targetMember = getTargetMember(activeMembers, targetUserId)

        // 3. Block if target has non-zero derived balance, or a settlement they could no longer resolve
        validateZeroBalance(groupId, targetUserId)
        validateNoPendingSettlements(groupId, targetUserId, self = false)

        phoneNumberRepository.setShown(groupId, targetUserId, shown = false)
        targetMember.status = MemberStatus.REMOVED
        targetMember.leftAt = Instant.now()
        groupMemberRepository.save(targetMember)

        auditLogService.log(
            groupId = groupId,
            action = AuditAction.MEMBER_REMOVED,
            resourceType = AuditResourceType.MEMBER,
            resourceId = targetUserId,
            beforeState = mapOf("status" to MemberStatus.ACTIVE.name),
            afterState = mapOf("status" to MemberStatus.REMOVED.name),
        )

        notificationService.notify(
            userIds = listOf(targetUserId),
            type = NotificationType.MEMBER_REMOVED,
            message = NotificationTexts.memberRemoved(group.name),
            groupId = groupId,
            resourceType = ResourceType.GROUP,
            resourceId = groupId,
        )
    }

    @Transactional
    fun leaveGroup(groupId: UUID) {
        val callerId = userService.getAuthenticatedUserId()

        if (!isActiveMember(groupId, callerId)) {
            throw UnauthorizedException("You are not an active member of this group.")
        }
        val group = internalLockGroup(groupId).apply { requireNotArchived() }

        // Read the members after the lock, so the checks below see any change that finished first
        val activeMembers = internalGetActiveGroupMembers(groupId)
        val callerMember = getCallerMember(activeMembers, callerId)

        // 1. Block if caller is the last admin
        if (callerMember.role == MemberRole.ADMIN) {
            val adminCount = activeMembers.count { it.role == MemberRole.ADMIN }
            if (adminCount <= 1) {
                throw BusinessRuleException("The last Admin cannot leave without first promoting another member.")
            }
        }

        // 2. Block if caller has non-zero derived balance, or a settlement they could no longer resolve
        validateZeroBalance(groupId, callerId)
        validateNoPendingSettlements(groupId, callerId, self = true)

        phoneNumberRepository.setShown(groupId, callerId, shown = false)
        callerMember.status = MemberStatus.LEFT
        callerMember.leftAt = Instant.now()
        groupMemberRepository.save(callerMember)

        auditLogService.log(
            groupId = groupId,
            action = AuditAction.MEMBER_LEFT,
            resourceType = AuditResourceType.MEMBER,
            resourceId = callerId,
            beforeState = mapOf("status" to MemberStatus.ACTIVE.name),
            afterState = mapOf("status" to MemberStatus.LEFT.name),
        )

        val remainingMembers = activeMembers.filter { it.user.id != callerId }
        notificationService.notify(
            userIds = remainingMembers.map { it.user.id },
            type = NotificationType.MEMBER_LEFT,
            message = NotificationTexts.memberLeft(callerId, group.name),
            groupId = groupId,
            resourceType = ResourceType.GROUP,
            resourceId = groupId,
        )
    }

    private fun updateGroupStatus(
        groupId: UUID,
        requiredStatus: GroupStatus,
        newStatus: GroupStatus,
        auditAction: AuditAction,
    ) {
        val userId = userService.getAuthenticatedUserId()
        validateAdminAccess(groupId, userId)
        val group = internalLockGroup(groupId)
        validateStatus(group, requiredStatus)

        val beforeSnapshot = group.toSnapshot()
        group.status = newStatus
        val updatedGroup = groupRepository.save(group)

        auditLog(group, auditAction, beforeSnapshot, updatedGroup.toSnapshot())

        val members = internalGetActiveGroupMembers(groupId)
        val (type, message) =
            if (newStatus == GroupStatus.ARCHIVED) {
                NotificationType.GROUP_ARCHIVED to NotificationTexts.groupArchived(userId, group.name)
            } else {
                NotificationType.GROUP_REACTIVATED to NotificationTexts.groupReactivated(userId, group.name)
            }
        notificationService.notify(
            userIds = members.map { it.user.id } - userId,
            type = type,
            message = message,
            groupId = groupId,
            resourceType = ResourceType.GROUP,
            resourceId = groupId,
        )
    }

    /**
     * Takes [userId] out of every group they are active in, for account deletion, by the rules
     * for leaving: a group where their balance isn't zero, a payment naming them is pending, or they are
     * the last admin while others remain blocks it, and all such groups are reported together. A group
     * they are the only active member of is archived. The others are told without the person's name.
     */
    internal fun internalLeaveAllForDeletion(userId: UUID) {
        val groups = groupMemberRepository.findGroupIdsByUserIdAndStatus(userId, MemberStatus.ACTIVE).map(::internalLockGroup)

        // Read after the locks, so the checks see any change that finished first
        val membersByGroup = groups.associate { it.id to internalGetActiveGroupMembers(it.id) }
        val blockers =
            groups.mapNotNull { group ->
                val members = membersByGroup.getValue(group.id)
                val self = members.single { it.user.id == userId }
                val balance = balanceService.getDerivedBalance(group.id, userId)
                val reason =
                    when {
                        balance < 0 -> {
                            "In ${group.name} you owe ${NotificationTexts.money(-balance, group.currency)}; settle up first."
                        }

                        balance > 0 -> {
                            "In ${group.name} you're owed ${NotificationTexts.money(balance, group.currency)}; settle up first."
                        }

                        settlementRepository.countPending(group.id, userId) > 0 -> {
                            "In ${group.name} a payment naming you is still pending; confirm, dispute or cancel it first."
                        }

                        self.role == MemberRole.ADMIN && members.size > 1 && members.count { it.role == MemberRole.ADMIN } == 1 -> {
                            "You're the only admin of ${group.name}; make someone else an admin first."
                        }

                        else -> {
                            null
                        }
                    }
                reason?.let { DeletionBlocker(group.id, it) }
            }
        if (blockers.isNotEmpty()) throw AccountDeletionBlockedException(blockers)

        val now = Instant.now()
        groups.forEach { group ->
            val members = membersByGroup.getValue(group.id)
            val self = members.single { it.user.id == userId }
            phoneNumberRepository.setShown(group.id, userId, shown = false)
            self.status = MemberStatus.LEFT
            self.leftAt = now
            groupMemberRepository.save(self)
            auditLogService.log(
                groupId = group.id,
                action = AuditAction.MEMBER_LEFT,
                resourceType = AuditResourceType.MEMBER,
                resourceId = userId,
                beforeState = mapOf("status" to MemberStatus.ACTIVE.name),
                afterState = mapOf("status" to MemberStatus.LEFT.name, "reason" to "ACCOUNT_DELETED"),
            )

            val others = members.filter { it.user.id != userId }
            if (others.isEmpty() && group.status == GroupStatus.ACTIVE) {
                val before = group.toSnapshot()
                group.status = GroupStatus.ARCHIVED
                groupRepository.save(group)
                auditLog(group, AuditAction.GROUP_ARCHIVED, before, group.toSnapshot())
            }
            notificationService.notify(
                userIds = others.map { it.user.id },
                type = NotificationType.MEMBER_LEFT,
                message = NotificationTexts.memberLeft(userId, group.name),
                groupId = group.id,
                resourceType = ResourceType.GROUP,
                resourceId = group.id,
            )
        }
    }

    internal fun internalGetActiveGroupMembers(groupId: UUID): List<GroupMember> =
        groupMemberRepository.findAllWithUserByGroupIdAndStatus(groupId, MemberStatus.ACTIVE)

    /**
     * Locks the group's row until the transaction ends. Every change to a group's balances, members,
     * roles or status calls this first, after the caller's access check and before reading anything
     * it validates, so two such changes never act on the same stale state.
     */
    internal fun internalLockGroup(groupId: UUID): Group =
        groupRepository.findByIdForUpdate(groupId) ?: throw GroupNotFoundException(groupId)

    /** Only the currency, so no group entity is loaded before [internalLockGroup] (a currency never changes). */
    internal fun internalGetGroupCurrency(groupId: UUID): String =
        groupRepository.findCurrencyById(groupId) ?: throw GroupNotFoundException(groupId)

    internal fun internalGetActiveMember(
        groupId: UUID,
        userId: UUID,
    ): GroupMember? = groupMemberRepository.findByGroupIdAndUserIdAndStatus(groupId, userId, MemberStatus.ACTIVE)

    /** Only the role, so no member entity is loaded before [internalLockGroup]. */
    internal fun internalGetActiveRole(
        groupId: UUID,
        userId: UUID,
    ): MemberRole? = groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(groupId, userId, MemberStatus.ACTIVE)

    /** Only the ids, so no member entity is loaded. */
    internal fun internalGetActiveUserIds(groupId: UUID): Set<UUID> =
        groupMemberRepository.findUserIdsByGroupIdAndStatus(groupId, MemberStatus.ACTIVE)

    /** Only the status, so no group entity is loaded before [internalLockGroup]; call after the access check. */
    internal fun internalIsArchived(groupId: UUID): Boolean =
        (groupRepository.findStatusById(groupId) ?: throw GroupNotFoundException(groupId)) == GroupStatus.ARCHIVED

    /** Where the person stands in the group, in one query, for reading only; null unless they are an active member. */
    internal fun internalGetStanding(
        groupId: UUID,
        userId: UUID,
    ): GroupStanding? = groupRepository.findStanding(groupId, userId)

    /** Active now or in the past (left or removed); invitations that were never accepted don't count. */
    internal fun internalHasBeenMember(
        groupId: UUID,
        userId: UUID,
    ): Boolean = groupMemberRepository.existsByGroupIdAndUserIdAndStatusIn(groupId, userId, FORMER_OR_ACTIVE)

    /** Records that a payment by [userId] was confirmed just now and left them owing nothing. */
    internal fun internalRecordSettledUp(
        groupId: UUID,
        userId: UUID,
    ) {
        groupMemberRepository.recordSettledUp(groupId, userId, Instant.now())
    }

    internal fun isActiveMember(
        groupId: UUID,
        userId: UUID,
    ): Boolean = groupMemberRepository.existsByGroupIdAndUserIdAndStatus(groupId, userId, MemberStatus.ACTIVE)

    private fun validateAdminAccess(
        groupId: UUID,
        userId: UUID,
    ) = internalRequireAdmin(groupId, userId, "Admin access required to modify group details.")

    /** Refuses anyone who is not an active admin of the group, with [deniedMessage] for active members. */
    internal fun internalRequireAdmin(
        groupId: UUID,
        userId: UUID,
        deniedMessage: String,
    ) {
        val role =
            groupMemberRepository.findRoleByGroupIdAndUserIdAndStatus(groupId, userId, MemberStatus.ACTIVE)
                ?: throw UnauthorizedException("You are not an active member of this group.")

        if (role != MemberRole.ADMIN) {
            throw UnauthorizedException(deniedMessage)
        }
    }

    private fun validateAdminFromMembers(
        activeMembers: List<GroupMember>,
        userId: UUID,
    ): GroupMember {
        val member = getCallerMember(activeMembers, userId)

        if (member.role != MemberRole.ADMIN) {
            throw UnauthorizedException("Admin access required to modify group details.")
        }
        return member
    }

    private fun validateStatus(
        group: Group,
        requiredStatus: GroupStatus,
    ) {
        when (requiredStatus) {
            GroupStatus.ACTIVE -> {
                group.requireNotArchived()
            }

            GroupStatus.ARCHIVED -> {
                if (group.status != GroupStatus.ARCHIVED) throw BusinessRuleException("Group is not archived.")
            }
        }
    }

    private fun getCallerMember(
        activeMembers: List<GroupMember>,
        callerId: UUID,
    ): GroupMember =
        activeMembers.find { it.user.id == callerId }
            ?: throw UnauthorizedException("You are not an active member of this group.")

    private fun getTargetMember(
        activeMembers: List<GroupMember>,
        targetUserId: UUID,
    ): GroupMember =
        activeMembers.find { it.user.id == targetUserId }
            ?: throw BusinessRuleException("User is not an active member of this group.")

    private fun validateZeroBalance(
        groupId: UUID,
        userId: UUID,
    ) {
        val balance = balanceService.getDerivedBalance(groupId, userId)
        if (balance != 0L) {
            throw UnsettledBalanceException(balance)
        }
    }

    private fun validateNoPendingSettlements(
        groupId: UUID,
        userId: UUID,
        self: Boolean,
    ) {
        val pending = settlementRepository.countPending(groupId, userId)
        if (pending > 0) throw PendingSettlementsException(pending, self)
    }

    private fun auditLog(
        group: Group,
        action: AuditAction,
        before: Map<String, Any?>?,
        after: Map<String, Any?>?,
    ) {
        auditLogService.log(
            groupId = group.id,
            action = action,
            resourceType = AuditResourceType.GROUP,
            resourceId = group.id,
            beforeState = before,
            afterState = after,
        )
    }

    private fun Group.toSnapshot(): Map<String, Any?> =
        mapOf(
            "id" to this.id,
            "name" to this.name,
            "description" to this.description,
            "currency" to this.currency,
            "status" to this.status.name,
            "endDate" to this.endDate?.toString(),
            "joinApprovalRequired" to this.joinApprovalRequired,
        )
}

private const val MAX_PAGE_SIZE = 100
private val MOST_RECENT_FIRST = Sort.by(Sort.Direction.DESC, "lastActivityAt")

private val FORMER_OR_ACTIVE = listOf(MemberStatus.ACTIVE, MemberStatus.LEFT, MemberStatus.REMOVED)
