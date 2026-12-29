package com.devspace.fairshareapi.settlements.service

import com.devspace.fairshareapi.audit.domain.AuditAction
import com.devspace.fairshareapi.audit.domain.AuditResourceType
import com.devspace.fairshareapi.audit.service.AuditLogService
import com.devspace.fairshareapi.comments.repository.CommentRepository
import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.domain.GroupStatus
import com.devspace.fairshareapi.groups.repository.GroupStanding
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.notifications.domain.NotificationType
import com.devspace.fairshareapi.notifications.domain.ResourceType
import com.devspace.fairshareapi.notifications.service.NotificationMessage
import com.devspace.fairshareapi.notifications.service.NotificationService
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import com.devspace.fairshareapi.settlements.domain.EarlierProof
import com.devspace.fairshareapi.settlements.domain.ProofType
import com.devspace.fairshareapi.settlements.domain.Settlement
import com.devspace.fairshareapi.settlements.domain.SettlementStatus
import com.devspace.fairshareapi.settlements.domain.SettlementStep
import com.devspace.fairshareapi.settlements.dto.DisputeRequest
import com.devspace.fairshareapi.settlements.dto.NewProofRequest
import com.devspace.fairshareapi.settlements.dto.SettlementDTO
import com.devspace.fairshareapi.settlements.dto.SettlementFilterRequest
import com.devspace.fairshareapi.settlements.dto.SettlementRequest
import com.devspace.fairshareapi.settlements.dto.toDTO
import com.devspace.fairshareapi.settlements.repository.EarlierProofRepository
import com.devspace.fairshareapi.settlements.repository.SettlementRepository
import com.devspace.fairshareapi.settlements.repository.SettlementState
import com.devspace.fairshareapi.shared.PageableSanitizer
import com.devspace.fairshareapi.shared.SearchPattern
import com.devspace.fairshareapi.shared.exception.ArchivedGroupException
import com.devspace.fairshareapi.shared.exception.BusinessRuleException
import com.devspace.fairshareapi.shared.exception.EditConflictException
import com.devspace.fairshareapi.shared.exception.FormerMemberBalanceException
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
 * Settlements: the caller says they paid another member, with mandatory proof. It stays
 * PENDING, and out of every balance, until the recipient confirms it or disputes it, or
 * the payer cancels it. A disputed one goes on with new proof, unless it is closed: the payer has recorded
 * another one to the same person, or settled up. Amounts are in minor units of the group's currency.
 */
@Service
class SettlementService(
    private val settlementRepository: SettlementRepository,
    private val earlierProofRepository: EarlierProofRepository,
    private val balanceService: BalanceService,
    private val groupService: GroupService,
    private val userService: UserService,
    private val userRepository: UserRepository,
    private val auditLogService: AuditLogService,
    private val notificationService: NotificationService,
    private val idempotencyService: IdempotencyService,
    private val imageUploads: ImageUploads,
    private val imageUrls: ImageUrls,
    private val commentRepository: CommentRepository,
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
        if (reference.isNullOrEmpty()) throw proofRequired()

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
        if (!request.proofReference.isNullOrBlank()) throw onlyOneProof()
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

    /** New proof for a disputed payment, backed by a payment reference. See [sendProof]. */
    @Transactional
    fun sendReference(
        groupId: UUID,
        settlementId: UUID,
        request: NewProofRequest,
        idempotencyKey: UUID?,
    ): IdempotentResult<SettlementDTO> {
        val callerId = userService.getAuthenticatedUserId()
        val reference = request.proofReference?.trim()
        checkBeforeLock(groupId, settlementId, callerId, request)
        if (reference.isNullOrEmpty()) throw proofRequired()

        val fingerprint = mapOf("groupId" to groupId, "settlementId" to settlementId, "body" to request)
        val result =
            idempotencyService.run(callerId, idempotencyKey, IdempotencyScope.SETTLEMENT_PROOF_SEND, fingerprint, UUID::class.java) {
                sendProof(groupId, settlementId, request, ProofType.TRANSACTION_REFERENCE, proofKey = null, reference = reference)
            }
        return IdempotentResult(toDTO(result.body), result.replayed)
    }

    /** New proof for a disputed payment, backed by a photo, which is stored and cleaned up as in [initiateWithPhoto]. */
    fun sendPhoto(
        groupId: UUID,
        settlementId: UUID,
        request: NewProofRequest,
        photo: MultipartFile,
        idempotencyKey: UUID?,
    ): IdempotentResult<SettlementDTO> {
        val callerId = userService.getAuthenticatedUserId()
        checkBeforeLock(groupId, settlementId, callerId, request)
        if (!request.proofReference.isNullOrBlank()) throw onlyOneProof()
        if (groupService.internalIsArchived(groupId)) throw ArchivedGroupException(groupId)

        val fingerprint =
            mapOf("groupId" to groupId, "settlementId" to settlementId, "body" to request, "photoSha256" to sha256(photo.bytes))
        return imageUploads.replace(photo, ImageKind.SETTLEMENT_PROOF, groupId) { key ->
            val result =
                idempotencyService.run(callerId, idempotencyKey, IdempotencyScope.SETTLEMENT_PROOF_SEND, fingerprint, UUID::class.java) {
                    sendProof(groupId, settlementId, request, ProofType.IMAGE, proofKey = key, reference = null)
                }
            // Never the earlier photo, which stays in the payment's history
            (if (result.replayed) key else null) to IdempotentResult(toDTO(result.body), result.replayed)
        }
    }

    /**
     * The recipient says the money arrived, maybe after disputing it, so the settlement counts in every balance from
     * now on. The limit is not checked again: the payment has happened, and if the balances moved meanwhile the
     * difference simply becomes a balance the other way.
     */
    @Transactional
    fun confirm(
        groupId: UUID,
        settlementId: UUID,
    ): SettlementDTO {
        val settlement = lockFor(SettlementStep.CONFIRM, groupId, settlementId)
        // A pending payment keeps its payer in the group, but a disputed one doesn't
        if (settlement.status == SettlementStatus.DISPUTED && !groupService.isActiveMember(groupId, settlement.payerId)) {
            throw FormerMemberBalanceException(listOf(displayName(settlement.payerId)), "This payment can't be confirmed")
        }
        resolve(
            settlement,
            SettlementStatus.CONFIRMED,
            AuditAction.SETTLEMENT_CONFIRMED,
            NotificationType.SETTLEMENT_CONFIRMED,
            settlement.payerId,
        ) { actor, currency -> NotificationTexts.settlementConfirmed(actor, settlement.amount, currency) }
        // From now on they can't object to the expenses this payment settled, and have no use for their disputed ones
        if (balanceService.getDerivedBalance(groupId, settlement.payerId) >= 0) {
            groupService.internalRecordSettledUp(groupId, settlement.payerId)
            settlementRepository.closeDisputes(groupId, settlement.payerId, recipientId = null, Instant.now())
        }
        return toDTO(settlement.id)
    }

    /**
     * The recipient says the payment did not arrive as described. The settlement never counts in a
     * balance, and the payer, told why, can send new proof.
     */
    @Transactional
    fun dispute(
        groupId: UUID,
        settlementId: UUID,
        request: DisputeRequest,
    ): SettlementDTO {
        val reason = request.reason!!.trim()
        val settlement = lockFor(SettlementStep.DISPUTE, groupId, settlementId)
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
     * The payer withdraws a settlement the recipient has not answered or has disputed, for example to record it
     * again with the right amount. It never counted in a balance; the row and any photo stay as a record.
     */
    @Transactional
    fun cancel(
        groupId: UUID,
        settlementId: UUID,
    ): SettlementDTO {
        val settlement = lockFor(SettlementStep.CANCEL, groupId, settlementId)
        resolve(
            settlement,
            SettlementStatus.CANCELLED,
            AuditAction.SETTLEMENT_CANCELLED,
            NotificationType.SETTLEMENT_CANCELLED,
            settlement.recipientId,
        ) { actor, currency -> NotificationTexts.settlementCancelled(actor, settlement.amount, currency) }
        return toDTO(settlement.id)
    }

    /** One settlement, for any active member; its photo link is signed afresh. */
    @Transactional(readOnly = true)
    fun getSettlement(
        groupId: UUID,
        settlementId: UUID,
    ): SettlementDTO {
        val standing = requireStanding(groupId)
        val settlement =
            settlementRepository.findByIdAndGroupId(settlementId, groupId) ?: throw SettlementNotFoundException(settlementId)
        return toDetailDTO(settlement, standing.currency, archived = standing.status == GroupStatus.ARCHIVED)
    }

    /**
     * A page of the group's settlements, newest first unless sorted by `createdAt`, `settledAt` or
     * `amount`, for any active member. Photo links are signed afresh on every item.
     */
    @Transactional(readOnly = true)
    fun getSettlements(
        groupId: UUID,
        filter: SettlementFilterRequest,
        pageable: Pageable,
    ): Page<SettlementDTO> {
        val standing = requireStanding(groupId)
        val page =
            PageableSanitizer.sanitize(pageable, allowedSorts = SORTABLE, tiebreakerColumn = "id")
        val statuses = filter.status.orEmpty().ifEmpty { SettlementStatus.entries }
        val settlements = settlementRepository.findForList(groupId, statuses, filter.userId, SearchPattern.containing(filter.q), page)
        val responses = toDTOs(groupId, settlements.content, standing.currency, archived = standing.status == GroupStatus.ARCHIVED)
        return PageImpl(responses, page, settlements.totalElements)
    }

    private fun requireStanding(groupId: UUID): GroupStanding =
        groupService.internalGetStanding(groupId, userService.getAuthenticatedUserId()) ?: throw noAccess()

    /**
     * Locks the group, then loads the settlement and checks that the caller may take the [step]. If the settlement
     * changed while this waited for the lock, the caller hasn't seen what they would be answering, so it is refused.
     */
    private fun lockFor(
        step: SettlementStep,
        groupId: UUID,
        settlementId: UUID,
    ): Settlement {
        val callerId = userService.getAuthenticatedUserId()
        groupService.internalGetActiveRole(groupId, callerId) ?: throw noAccess()
        val seen = settlementRepository.findState(settlementId, groupId)

        val group = groupService.internalLockGroup(groupId)
        if (!groupService.isActiveMember(groupId, callerId)) throw noAccess()
        group.requireNotArchived()
        val settlement =
            settlementRepository.findByIdAndGroupId(settlementId, groupId) ?: throw SettlementNotFoundException(settlementId)
        if (!step.isFor(settlement, callerId)) throw notTheirs(step)
        if (!step.isPossible(settlement)) throw notPossible(settlement)
        if (settlement.state() != seen) throw EditConflictException("payment", step.saying())
        return settlement
    }

    private fun Settlement.state() = SettlementState(payerId, status, proofSentAt, resolvedAt, closedAt)

    private fun SettlementStep.saying() =
        when (this) {
            SettlementStep.CONFIRM -> "confirming"
            SettlementStep.DISPUTE -> "disputing"
            SettlementStep.SEND_PROOF -> "sending new proof for"
            SettlementStep.CANCEL -> "cancelling"
        }

    private fun notTheirs(step: SettlementStep): UnauthorizedException {
        val action =
            when (step) {
                SettlementStep.CONFIRM -> "confirm it"
                SettlementStep.DISPUTE -> "dispute it"
                SettlementStep.SEND_PROOF -> "send new proof for it"
                SettlementStep.CANCEL -> "cancel it"
            }
        return UnauthorizedException("Only the person who ${if (step.byPayer) "made" else "received"} the payment can $action.")
    }

    private fun notPossible(settlement: Settlement) =
        InvalidStateTransitionException(
            when {
                settlement.status == SettlementStatus.PENDING -> {
                    "This payment hasn't been answered yet, so it needs no new proof."
                }

                settlement.closedAt != null -> {
                    "This disputed payment is closed: the payer has recorded another one or settled up since."
                }

                else -> {
                    "This settlement is ${settlement.status.name.lowercase()}, so it is no longer pending."
                }
            },
        )

    /**
     * Moves a locked, open [settlement] to [status], audits it, and tells [notify], the other person,
     * with the [message] made from whoever acted and the group's currency.
     */
    private fun resolve(
        settlement: Settlement,
        status: SettlementStatus,
        action: AuditAction,
        notification: NotificationType,
        notify: UUID,
        details: Map<String, Any?> = emptyMap(),
        message: (actor: UUID, currency: String) -> NotificationMessage,
    ) {
        val before = settlement.status
        settlement.resolve(status, Instant.now())
        settlementRepository.saveAndFlush(settlement)

        auditLogService.log(
            groupId = settlement.groupId,
            action = action,
            resourceType = AuditResourceType.SETTLEMENT,
            resourceId = settlement.id,
            beforeState = mapOf("status" to before.name),
            afterState = mapOf("status" to status.name, "resolvedAt" to settlement.resolvedAt.toString()) + details,
        )
        val actorId = if (notify == settlement.payerId) settlement.recipientId else settlement.payerId
        notificationService.notify(
            userIds = listOf(notify),
            type = notification,
            message = message(actorId, groupService.internalGetGroupCurrency(settlement.groupId)),
            groupId = settlement.groupId,
            resourceType = ResourceType.SETTLEMENT,
            resourceId = settlement.id,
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
        checkDate(request.settledAt)
    }

    /** The same for new proof. Its status is left to the lock, as a retry finds the payment pending already. */
    private fun checkBeforeLock(
        groupId: UUID,
        settlementId: UUID,
        callerId: UUID,
        request: NewProofRequest,
    ) {
        groupService.internalGetActiveRole(groupId, callerId) ?: throw noAccess()
        val state = settlementRepository.findState(settlementId, groupId) ?: throw SettlementNotFoundException(settlementId)
        if (state.payerId != callerId) throw notTheirs(SettlementStep.SEND_PROOF)
        checkDate(request.settledAt)
    }

    private fun checkDate(settledAt: LocalDate?) {
        if (settledAt?.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1)) == true) {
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
        val recipientId = request.recipientId
        val disputed = settlementRepository.findOpenDisputes(groupId, callerId, recipientId)
        // Lock before reading anything checked below, so two settlements can't both use the same balance
        val group = groupService.internalLockGroup(groupId)
        if (!groupService.isActiveMember(groupId, callerId)) throw noAccess()
        group.requireNotArchived()
        if (!groupService.internalHasBeenMember(groupId, recipientId)) throw MemberNotFoundException(recipientId)

        // Confirmed while this one waited for the lock: it may well be the same payment, sent again
        if (disputed.isNotEmpty() && settlementRepository.existsByIdInAndStatus(disputed, SettlementStatus.CONFIRMED)) {
            throw InvalidStateTransitionException(
                "${displayName(recipientId)} has just confirmed your earlier payment. If this is another one, record it again.",
            )
        }
        requireNoPending(groupId, callerId, recipientId)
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

        settlementRepository.closeDisputes(groupId, callerId, recipientId, Instant.now())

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
            message = NotificationTexts.settlementInitiated(callerId, settlement.amount, group.currency, reference),
            groupId = groupId,
            resourceType = ResourceType.SETTLEMENT,
            resourceId = settlement.id,
        )
        return settlement.id
    }

    /**
     * New proof for a disputed payment, which then waits for the recipient again. The amount and the people stay, so
     * it has to fit what is owed by now, like a new payment. The disputed proof is kept as history.
     */
    private fun sendProof(
        groupId: UUID,
        settlementId: UUID,
        request: NewProofRequest,
        proofType: ProofType,
        proofKey: String?,
        reference: String?,
    ): UUID {
        val settlement = lockFor(SettlementStep.SEND_PROOF, groupId, settlementId)
        requireNoPending(groupId, settlement.payerId, settlement.recipientId)
        val maximum = maximumSettlement(groupId, settlement.payerId, settlement.recipientId)
        if (settlement.amount > maximum) {
            throw SettlementExceedsBalanceException(
                maximum,
                "This payment is more than you owe or they are owed by now: the most you can settle is $maximum. " +
                    "You can cancel it and record a new one.",
            )
        }

        val earlier =
            settlement.sendProof(
                type = proofType,
                key = proofKey,
                reference = reference,
                note = request.note?.trim()?.ifEmpty { null },
                settledAt = request.settledAt ?: LocalDate.now(ZoneOffset.UTC),
                at = Instant.now(),
            )
        earlierProofRepository.save(earlier)
        settlementRepository.saveAndFlush(settlement)

        auditLogService.log(
            groupId = groupId,
            action = AuditAction.SETTLEMENT_PROOF_SENT,
            resourceType = AuditResourceType.SETTLEMENT,
            resourceId = settlement.id,
            beforeState = mapOf("status" to SettlementStatus.DISPUTED.name),
            afterState =
                mapOf(
                    "status" to settlement.status.name,
                    "proofType" to proofType.name,
                    "proofKey" to proofKey,
                    "proofReference" to reference,
                    "settledAt" to settlement.settledAt.toString(),
                ),
        )
        val currency = groupService.internalGetGroupCurrency(groupId)
        notificationService.notify(
            userIds = listOf(settlement.recipientId),
            type = NotificationType.SETTLEMENT_PROOF_SENT,
            message = NotificationTexts.settlementProofSent(settlement.payerId, settlement.amount, currency, reference),
            groupId = groupId,
            resourceType = ResourceType.SETTLEMENT,
            resourceId = settlement.id,
        )
        return settlement.id
    }

    private fun requireNoPending(
        groupId: UUID,
        payerId: UUID,
        recipientId: UUID,
    ) {
        if (settlementRepository.existsByGroupIdAndPayerIdAndRecipientIdAndStatus(
                groupId,
                payerId,
                recipientId,
                SettlementStatus.PENDING,
            )
        ) {
            throw PendingSettlementException(displayName(recipientId))
        }
    }

    private fun maximumSettlement(
        groupId: UUID,
        payerId: UUID,
        recipientId: UUID,
    ): Long {
        val balances = balanceService.deriveBalances(groupId)
        return SettlementLimit.of(
            payerBalance = balances[payerId] ?: 0L,
            recipientBalance = balances[recipientId] ?: 0L,
            pendingFromPayer = settlementRepository.sumPendingPaidBy(groupId, payerId),
            pendingToRecipient = settlementRepository.sumPendingReceivedBy(groupId, recipientId),
        )
    }

    // Built from the stored row, also on a replay, so the photo's link is always freshly signed
    private fun toDTO(settlementId: UUID): SettlementDTO {
        val settlement = settlementRepository.findById(settlementId).orElseThrow { SettlementNotFoundException(settlementId) }
        val groupId = settlement.groupId
        return toDetailDTO(settlement, groupService.internalGetGroupCurrency(groupId), groupService.internalIsArchived(groupId))
    }

    private fun toDetailDTO(
        settlement: Settlement,
        currency: String,
        archived: Boolean,
    ): SettlementDTO =
        toDTOs(settlement.groupId, listOf(settlement), currency, archived) {
            earlierProofRepository.findAllBySettlementIdOrderBySentAt(it)
        }.single()

    /**
     * Responses for [settlements] of one group, with every payer and recipient loaded in one query.
     * Photo links are signed afresh each time, from the stored key. Without [earlierProofs], which finds
     * those of one payment, the history is left out.
     */
    private fun toDTOs(
        groupId: UUID,
        settlements: List<Settlement>,
        currency: String,
        archived: Boolean,
        earlierProofs: ((UUID) -> List<EarlierProof>)? = null,
    ): List<SettlementDTO> {
        if (settlements.isEmpty()) return emptyList()
        val users = userRepository.findAllById(settlements.flatMap { listOf(it.payerId, it.recipientId) }.toSet()).associateBy { it.id }
        val callerId = userService.getAuthenticatedUserId()
        val active = groupService.internalGetActiveUserIds(groupId)
        val commentCounts = commentRepository.countOnSettlements(settlements.map { it.id }).associate { it.onId to it.comments }
        return settlements.map {
            it.toDTO(
                payer = users.getValue(it.payerId),
                recipient = users.getValue(it.recipientId),
                currency = currency,
                imageUrls = imageUrls,
                may = if (archived) emptySet() else possibleSteps(it, callerId, active),
                commentCount = commentCounts[it.id] ?: 0L,
                canComment = !archived,
                earlier = earlierProofs?.invoke(it.id),
            )
        }
    }

    private fun possibleSteps(
        settlement: Settlement,
        callerId: UUID,
        active: Set<UUID>,
    ): Set<SettlementStep> =
        SettlementStep.entries
            .filter { it.isFor(settlement, callerId) && it.isPossible(settlement) }
            .filter { it != SettlementStep.CONFIRM || settlement.payerId in active }
            .toSet()

    private fun sha256(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun proofRequired() =
        BusinessRuleException("Proof is required: send a payment reference, or a photo of the payment as a multipart request.")

    private fun onlyOneProof() = BusinessRuleException("Send either a payment reference or a photo of the payment as proof, not both.")

    private fun noAccess() = UnauthorizedException("You do not have access to this group.")
}

// The fields the settlement list can be sorted by; anything else is a 400
private val SORTABLE = mapOf("createdAt" to "createdAt", "settledAt" to "settledAt", "amount" to "amount")
