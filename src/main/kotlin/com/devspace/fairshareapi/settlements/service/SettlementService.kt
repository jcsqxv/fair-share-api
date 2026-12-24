package com.devspace.fairshareapi.settlements.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationMessage
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import com.devspace.fairshareapi.settlements.domain.ProofType
import com.devspace.fairshareapi.settlements.domain.Settlement
import com.devspace.fairshareapi.settlements.domain.SettlementStatus
import com.devspace.fairshareapi.settlements.dto.DisputeRequest
import com.devspace.fairshareapi.settlements.dto.SettlementDTO
import com.devspace.fairshareapi.settlements.dto.SettlementFilterRequest
import com.devspace.fairshareapi.settlements.dto.SettlementRequest
import com.devspace.fairshareapi.settlements.dto.toDTO
import com.devspace.fairshareapi.settlements.repository.SettlementRepository
import com.devspace.fairshareapi.shared.PageableSanitizer
import com.devspace.fairshareapi.shared.exception.ArchivedGroupException
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.InvalidStateTransitionException
import com.devspace.fairshareapi.shared.exception.MemberNotFoundException
import com.devspace.fairshareapi.shared.exception.PendingSettlementException
import com.devspace.fairshareapi.shared.exception.SettlementExceedsBalanceException
import com.devspace.fairshareapi.shared.exception.SettlementNotFoundException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.shared.idempotency.IdempotencyScope
import com.devspace.fairshareapi.shared.idempotency.IdempotencyService
import com.devspace.fairshareapi.shared.idempotency.IdempotentResult
import com.devspace.fairshareapi.shared.storage.ImageKind
import com.devspace.fairshareapi.shared.storage.ImageUploads
import com.devspace.fairshareapi.shared.storage.ImageUrls
import com.devspace.fairshareapi.users.repository.UserRepository
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.UUID

/**
 * Settlements: the caller says they paid another member, with mandatory proof (FS-033). It stays
 * PENDING, and out of every balance, until the recipient confirms it (FS-034) or disputes it (FS-035), or
 * the payer cancels it (FS-036). Amounts are in minor units of the group's currency.
 */
@Service
class SettlementService(
    private val settlementRepository: SettlementRepository,
    private val balanceService: BalanceService,
    private val groupService: GroupService,
    private val userService: UserService,
    private val userRepository: UserRepository,
    private val auditLogService: AuditLogService,
    private val notificationService: NotificationService,
    private val idempotencyService: IdempotencyService,
    private val imageUploads: ImageUploads,
    private val imageUrls: ImageUrls,
) {
    /** Backed by a payment reference. A repeat with the same [idempotencyKey] and request returns the first result. */
    @Transactional
    fun initiateWithReference(
        groupId: UUID,
        request: SettlementRequest,
        idempotencyKey: UUID?,
    ): IdempotentResult<SettlementDTO> {
        val callerId = userService.getAuthenticatedUserId()
        val reference = request.proofReference?.trim()
        checkBeforeLock(groupId, callerId, request)
        if (reference.isNullOrEmpty()) {
            throw BusinessRuleException("Proof is required: send a payment reference, or a photo of the payment as a multipart request.")
        }

        val result =
            idempotencyService.run(
                callerId,
                idempotencyKey,
                IdempotencyScope.SETTLEMENT_CREATE,
                mapOf(
                    "groupId" to groupId,
                    "body" to request,
                ),
                UUID::class.java,
            ) {
                initiate(groupId, callerId, request, ProofType.TRANSACTION_REFERENCE, proofKey = null, reference = reference)
            }
        return IdempotentResult(toDTO(result.body), result.replayed)
    }

    /**
     * Backed by a photo. Every check runs before the upload, so a refused request stores nothing; if the
     * save fails, the photo is deleted, and a replayed request deletes the copy it just uploaded.
     */
    fun initiateWithPhoto(
        groupId: UUID,
        request: SettlementRequest,
        photo: MultipartFile,
        idempotencyKey: UUID?,
    ): IdempotentResult<SettlementDTO> {
        val callerId = userService.getAuthenticatedUserId()
        checkBeforeLock(groupId, callerId, request)
        if (!request.proofReference.isNullOrBlank()) {
            throw BusinessRuleException("Send either a payment reference or a photo of the payment as proof, not both.")
        }
        if (groupService.internalIsArchived(groupId)) throw ArchivedGroupException(groupId)

        // The photo is part of the request, so a retry with a different photo is a different request
        val fingerprint = mapOf("groupId" to groupId, "body" to request, "photoSha256" to sha256(photo.bytes))
        return imageUploads.replace(photo, ImageKind.SETTLEMENT_PROOF, groupId) { key ->
            val result =
                idempotencyService.run(callerId, idempotencyKey, IdempotencyScope.SETTLEMENT_CREATE, fingerprint, UUID::class.java) {
                    initiate(groupId, callerId, request, ProofType.IMAGE, proofKey = key, reference = null)
                }
            // replace() deletes the key returned here: the unused upload of a replayed request
            (if (result.replayed) key else null) to IdempotentResult(toDTO(result.body), result.replayed)
        }
    }

    /**
     * The recipient says the money arrived, so the settlement counts in every balance from now on. The
     * limit is not checked again: the payment has happened, and if the balances moved meanwhile the
     * difference simply becomes a balance the other way.
     */
    @Transactional
    fun confirm(
        groupId: UUID,
        settlementId: UUID,
    ): SettlementDTO {
        val settlement = lockPending(groupId, settlementId, Party.RECIPIENT, "confirm")
        resolve(
            settlement,
            SettlementStatus.CONFIRMED,
            AuditAction.SETTLEMENT_CONFIRMED,
            NotificationType.SETTLEMENT_CONFIRMED,
            settlement.payerId,
        ) { actor, currency -> NotificationTexts.settlementConfirmed(actor, settlement.amount, currency) }
        return toDTO(settlement.id)
    }

    /**
     * The recipient says the payment did not arrive as described. The settlement never counts in a
     * balance, and the payer, told why, can start a new one.
     */
    @Transactional
    fun dispute(
        groupId: UUID,
        settlementId: UUID,
        request: DisputeRequest,
    ): SettlementDTO {
        val reason = request.reason!!.trim()
        val settlement = lockPending(groupId, settlementId, Party.RECIPIENT, "dispute")
        settlement.disputeReason = reason
        resolve(
            settlement,
            SettlementStatus.DISPUTED,
            AuditAction.SETTLEMENT_DISPUTED,
            NotificationType.SETTLEMENT_DISPUTED,
            settlement.payerId,
            details = mapOf("disputeReason" to reason),
        ) { actor, currency -> NotificationTexts.settlementDisputed(actor, settlement.amount, currency, reason) }
        return toDTO(settlement.id)
    }

    /**
     * The payer withdraws a settlement the recipient has not answered, for example to send it again with
     * the right amount or proof. It never counted in a balance; the row and any photo stay as a record.
     */
    @Transactional
    fun cancel(
        groupId: UUID,
        settlementId: UUID,
    ): SettlementDTO {
        val settlement = lockPending(groupId, settlementId, Party.PAYER, "cancel")
        resolve(
            settlement,
            SettlementStatus.CANCELLED,
            AuditAction.SETTLEMENT_CANCELLED,
            NotificationType.SETTLEMENT_CANCELLED,
            settlement.recipientId,
        ) { actor, currency -> NotificationTexts.settlementCancelled(actor, settlement.amount, currency) }
        return toDTO(settlement.id)
    }

    /** One settlement, for any active member; its photo link is signed afresh (FS-037). */
    @Transactional(readOnly = true)
    fun getSettlement(
        groupId: UUID,
        settlementId: UUID,
    ): SettlementDTO {
        requireActiveMember(groupId)
        val settlement =
            settlementRepository.findByIdAndGroupId(settlementId, groupId) ?: throw SettlementNotFoundException(settlementId)
        return toDTOs(groupId, listOf(settlement)).single()
    }

    /**
     * A page of the group's settlements, newest first unless sorted by `createdAt`, `settledAt` or
     * `amount`, for any active member (FS-038). Photo links are signed afresh on every item.
     */
    @Transactional(readOnly = true)
    fun getSettlements(
        groupId: UUID,
        filter: SettlementFilterRequest,
        pageable: Pageable,
    ): Page<SettlementDTO> {
        requireActiveMember(groupId)
        val page =
            PageableSanitizer.sanitize(pageable, allowedSorts = SORTABLE, tiebreakerColumn = "id")
        val statuses = filter.status.orEmpty().ifEmpty { SettlementStatus.entries }
        val settlements = settlementRepository.findForList(groupId, statuses, filter.userId, page)
        return PageImpl(toDTOs(groupId, settlements.content), page, settlements.totalElements)
    }

    private fun requireActiveMember(groupId: UUID) {
        if (!groupService.isActiveMember(groupId, userService.getAuthenticatedUserId())) throw noAccess()
    }

    /** Who may move a pending settlement on: the recipient confirms or disputes it, the payer cancels it. */
    private enum class Party { PAYER, RECIPIENT }

    /**
     * Locks the group, then loads the settlement and checks the caller is its [party] and it is still
     * PENDING. Locking before the read stops confirm, dispute and cancel racing on one settlement.
     */
    private fun lockPending(
        groupId: UUID,
        settlementId: UUID,
        party: Party,
        verb: String,
    ): Settlement {
        val callerId = userService.getAuthenticatedUserId()
        groupService.internalGetActiveRole(groupId, callerId) ?: throw noAccess()

        val group = groupService.internalLockGroup(groupId)
        if (!groupService.isActiveMember(groupId, callerId)) throw noAccess()
        group.requireNotArchived()
        val settlement =
            settlementRepository.findByIdAndGroupId(settlementId, groupId) ?: throw SettlementNotFoundException(settlementId)
        val partyId = if (party == Party.RECIPIENT) settlement.recipientId else settlement.payerId
        if (partyId != callerId) {
            val who = if (party == Party.RECIPIENT) "received" else "made"
            throw UnauthorizedException("Only the person who $who the payment can $verb it.")
        }
        if (settlement.status != SettlementStatus.PENDING) {
            throw InvalidStateTransitionException("This settlement is ${settlement.status.name.lowercase()}, so it is no longer pending.")
        }
        return settlement
    }

    /**
     * Moves a locked, pending [settlement] to [status], audits it, and tells [notify], the other person,
     * with the [message] made from the name of whoever acted and the group's currency.
     */
    private fun resolve(
        settlement: Settlement,
        status: SettlementStatus,
        action: AuditAction,
        notification: NotificationType,
        notify: UUID,
        details: Map<String, Any?> = emptyMap(),
        message: (actor: String, currency: String) -> NotificationMessage,
    ) {
        settlement.status = status
        settlement.resolvedAt = Instant.now()
        settlementRepository.saveAndFlush(settlement)

        auditLogService.log(
            groupId = settlement.groupId,
            action = action,
            resourceType = AuditResourceType.SETTLEMENT,
            resourceId = settlement.id,
            beforeState = mapOf("status" to SettlementStatus.PENDING.name),
            afterState = mapOf("status" to status.name, "resolvedAt" to settlement.resolvedAt.toString()) + details,
        )
        val actorId = if (notify == settlement.payerId) settlement.recipientId else settlement.payerId
        notificationService.notify(
            userIds = listOf(notify),
            type = notification,
            message = message(displayName(actorId), groupService.internalGetGroupCurrency(settlement.groupId)),
            groupId = settlement.groupId,
            resourceType = ResourceType.SETTLEMENT,
            resourceId = settlement.id,
            email = true,
        )
    }

    private fun displayName(userId: UUID): String = userRepository.findById(userId).map { it.displayName }.orElse("Someone")

    /** Checks that need no lock, run first so a refused photo is never uploaded; repeated under the lock. */
    private fun checkBeforeLock(
        groupId: UUID,
        callerId: UUID,
        request: SettlementRequest,
    ) {
        groupService.internalGetActiveRole(groupId, callerId) ?: throw noAccess()
        if (request.recipientId == callerId) throw BusinessRuleException("You can't settle up with yourself.")
        if (!groupService.internalHasBeenMember(groupId, request.recipientId)) throw MemberNotFoundException(request.recipientId)
        if (request.settledAt?.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1)) == true) {
            throw BusinessRuleException("The payment date cannot be more than 1 day in the future.")
        }
    }

    private fun initiate(
        groupId: UUID,
        callerId: UUID,
        request: SettlementRequest,
        proofType: ProofType,
        proofKey: String?,
        reference: String?,
    ): UUID {
        // Lock before reading anything checked below, so two settlements can't both use the same balance
        val group = groupService.internalLockGroup(groupId)
        if (!groupService.isActiveMember(groupId, callerId)) throw noAccess()
        group.requireNotArchived()
        val recipientId = request.recipientId
        if (!groupService.internalHasBeenMember(groupId, recipientId)) throw MemberNotFoundException(recipientId)

        if (settlementRepository.existsByGroupIdAndPayerIdAndRecipientIdAndStatus(
                groupId,
                callerId,
                recipientId,
                SettlementStatus.PENDING,
            )
        ) {
            throw PendingSettlementException(recipientId)
        }
        val maximum = maximumSettlement(groupId, callerId, recipientId)
        if (request.amount > maximum) throw SettlementExceedsBalanceException(maximum)

        val settlement =
            settlementRepository.saveAndFlush(
                Settlement(
                    groupId = groupId,
                    payerId = callerId,
                    recipientId = recipientId,
                    amount = request.amount,
                    proofType = proofType,
                    proofKey = proofKey,
                    proofReference = reference,
                    note = request.note?.trim()?.ifEmpty { null },
                    settledAt = request.settledAt ?: LocalDate.now(ZoneOffset.UTC),
                ),
            )

        auditLogService.log(
            groupId = groupId,
            action = AuditAction.SETTLEMENT_INITIATED,
            resourceType = AuditResourceType.SETTLEMENT,
            resourceId = settlement.id,
            beforeState = null,
            afterState =
                mapOf(
                    "payerId" to callerId,
                    "recipientId" to recipientId,
                    "amount" to settlement.amount,
                    "proofType" to proofType.name,
                    "proofKey" to proofKey,
                    "proofReference" to reference,
                    "settledAt" to settlement.settledAt.toString(),
                ),
        )
        notificationService.notify(
            userIds = listOf(recipientId),
            type = NotificationType.SETTLEMENT_INITIATED,
            message = NotificationTexts.settlementInitiated(displayName(callerId), settlement.amount, group.currency, reference),
            groupId = groupId,
            resourceType = ResourceType.SETTLEMENT,
            resourceId = settlement.id,
            email = true,
        )
        return settlement.id
    }

    /**
     * The smaller of what the payer owes the group and what the recipient is owed, both net, less what is
     * already pending: the payer's outgoing settlements and the recipient's incoming ones. Net, not
     * pairwise, so any payment in the simplified plan fits, even between two people with no direct debt.
     */
    private fun maximumSettlement(
        groupId: UUID,
        payerId: UUID,
        recipientId: UUID,
    ): Long {
        val balances = balanceService.deriveBalances(groupId)
        val payerOwes = maxOf(-(balances[payerId] ?: 0L), 0L) - settlementRepository.sumPendingPaidBy(groupId, payerId)
        val recipientIsOwed = maxOf(balances[recipientId] ?: 0L, 0L) - settlementRepository.sumPendingReceivedBy(groupId, recipientId)
        return maxOf(minOf(payerOwes, recipientIsOwed), 0L)
    }

    // Built from the stored row, also on a replay, so the photo's link is always freshly signed
    private fun toDTO(settlementId: UUID): SettlementDTO {
        val settlement = settlementRepository.findById(settlementId).orElseThrow { SettlementNotFoundException(settlementId) }
        return toDTOs(settlement.groupId, listOf(settlement)).single()
    }

    /**
     * Responses for [settlements] of one group, with every payer and recipient loaded in one query and
     * the currency once. Photo links are signed afresh each time, from the stored key.
     */
    private fun toDTOs(
        groupId: UUID,
        settlements: List<Settlement>,
    ): List<SettlementDTO> {
        if (settlements.isEmpty()) return emptyList()
        val users = userRepository.findAllById(settlements.flatMap { listOf(it.payerId, it.recipientId) }.toSet()).associateBy { it.id }
        val currency = groupService.internalGetGroupCurrency(groupId)
        return settlements.map {
            it.toDTO(
                payer = users.getValue(it.payerId),
                recipient = users.getValue(it.recipientId),
                currency = currency,
                imageUrls = imageUrls,
            )
        }
    }

    private fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun noAccess() = UnauthorizedException("You do not have access to this group.")
}

// The fields the settlement list can be sorted by; anything else is a 400
private val SORTABLE = mapOf("createdAt" to "createdAt", "settledAt" to "settledAt", "amount" to "amount")
