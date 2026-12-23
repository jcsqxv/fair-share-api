package com.devspace.fairshareapi.settlements.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.settlements.domain.ProofType
import com.devspace.fairshareapi.settlements.domain.Settlement
import com.devspace.fairshareapi.settlements.domain.SettlementStatus
import com.devspace.fairshareapi.settlements.dto.SettlementDTO
import com.devspace.fairshareapi.settlements.dto.SettlementRequest
import com.devspace.fairshareapi.settlements.dto.toDTO
import com.devspace.fairshareapi.settlements.repository.SettlementRepository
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
 * PENDING, and out of every balance, until the recipient confirms it (FS-034). Amounts are in minor units
 * of the group's currency.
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
        val callerId = userService.getAuthenticatedUserId()
        groupService.internalGetActiveRole(groupId, callerId) ?: throw noAccess()

        // Lock before reading the settlement, so confirm, dispute and cancel can't race on it
        val group = groupService.internalLockGroup(groupId)
        if (!groupService.isActiveMember(groupId, callerId)) throw noAccess()
        group.requireNotArchived()
        val settlement =
            settlementRepository.findByIdAndGroupId(settlementId, groupId) ?: throw SettlementNotFoundException(settlementId)
        if (settlement.recipientId != callerId) {
            throw UnauthorizedException("Only the person who received the payment can confirm it.")
        }
        if (settlement.status != SettlementStatus.PENDING) {
            throw InvalidStateTransitionException("This settlement is ${settlement.status.name.lowercase()}, so it can't be confirmed.")
        }

        settlement.status = SettlementStatus.CONFIRMED
        settlement.resolvedAt = Instant.now()
        settlementRepository.saveAndFlush(settlement)

        auditLogService.log(
            groupId = groupId,
            action = AuditAction.SETTLEMENT_CONFIRMED,
            resourceType = AuditResourceType.SETTLEMENT,
            resourceId = settlement.id,
            beforeState = mapOf("status" to SettlementStatus.PENDING.name),
            afterState = mapOf("status" to settlement.status.name, "resolvedAt" to settlement.resolvedAt.toString()),
        )
        notificationService.sendNotification(
            userId = settlement.payerId,
            type = NotificationType.SETTLEMENT_CONFIRMED,
            resourceId = settlement.id,
            resourceType = ResourceType.SETTLEMENT,
            inApp = true,
            email = true,
        )
        return toDTO(settlement.id)
    }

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
        notificationService.sendNotification(
            userId = recipientId,
            type = NotificationType.SETTLEMENT_INITIATED,
            resourceId = settlement.id,
            resourceType = ResourceType.SETTLEMENT,
            inApp = true,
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
        val users = userRepository.findAllById(setOf(settlement.payerId, settlement.recipientId)).associateBy { it.id }
        return settlement.toDTO(
            payer = users.getValue(settlement.payerId),
            recipient = users.getValue(settlement.recipientId),
            currency = groupService.internalGetGroupCurrency(settlement.groupId),
            imageUrls = imageUrls,
        )
    }

    private fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun noAccess() = UnauthorizedException("You do not have access to this group.")
}
