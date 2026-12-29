package com.devspace.fairshareapi.paymentdetails.service

import com.devspace.fairshareapi.expenses.balances.service.BalanceService
import com.devspace.fairshareapi.groups.service.GroupService
import com.devspace.fairshareapi.notifications.service.NotificationTexts
import com.devspace.fairshareapi.notifications.service.SecurityEmails
import com.devspace.fairshareapi.paymentdetails.domain.PaymentDetail
import com.devspace.fairshareapi.paymentdetails.dto.PaymentDetailDTO
import com.devspace.fairshareapi.paymentdetails.dto.PaymentDetailRequest
import com.devspace.fairshareapi.paymentdetails.dto.toDTO
import com.devspace.fairshareapi.paymentdetails.repository.PaymentDetailRepository
import com.devspace.fairshareapi.shared.exception.BadRequestException
import com.devspace.fairshareapi.shared.exception.PaymentDetailNotFoundException
import com.devspace.fairshareapi.shared.exception.UnauthorizedException
import com.devspace.fairshareapi.users.service.UserService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Where people get paid. FairShare moves no money: it only says where to send it, to someone who has to pay.
 * Every change is reported to its owner by email, and to nobody else: it is not in any activity or audit log.
 */
@Service
class PaymentDetailService(
    private val paymentDetailRepository: PaymentDetailRepository,
    private val userService: UserService,
    private val groupService: GroupService,
    private val balanceService: BalanceService,
    private val securityEmails: SecurityEmails,
) {
    @Transactional(readOnly = true)
    fun getOwn(): List<PaymentDetailDTO> = findFor(userService.getAuthenticatedUserId())

    @Transactional
    fun add(request: PaymentDetailRequest): PaymentDetailDTO {
        val user = userService.internalLockAuthenticatedUser()
        if (paymentDetailRepository.countByUserId(user.id) >= MAX_PER_PERSON) {
            throw BadRequestException(
                "PAYMENT_DETAILS_LIMIT_REACHED",
                "You can have at most $MAX_PER_PERSON payment details. Remove one to add another.",
            )
        }
        val added =
            paymentDetailRepository.save(
                PaymentDetail(
                    userId = user.id,
                    kind = request.kind,
                    service = request.service.trim(),
                    number = request.number.trim(),
                    accountName = request.accountName.trim(),
                    changedAt = now(),
                ),
            )
        securityEmails.paymentDetailsChanged(user, NotificationTexts.paymentDetailAdded(added.service))
        return added.toDTO(Instant.now())
    }

    /** Saving it as it is changes nothing: not its time either, and nobody is told. */
    @Transactional
    fun update(
        id: UUID,
        request: PaymentDetailRequest,
    ): PaymentDetailDTO {
        val user = userService.internalLockAuthenticatedUser()
        val detail = findOwn(id, user.id)
        val before = detail.values()
        val previousService = detail.service
        detail.apply {
            kind = request.kind
            service = request.service.trim()
            number = request.number.trim()
            accountName = request.accountName.trim()
        }
        if (detail.values() != before) {
            detail.changedAt = now()
            securityEmails.paymentDetailsChanged(user, NotificationTexts.paymentDetailChanged(previousService, detail.service))
        }
        return detail.toDTO(Instant.now())
    }

    @Transactional
    fun remove(id: UUID) {
        val user = userService.internalLockAuthenticatedUser()
        val detail = findOwn(id, user.id)
        paymentDetailRepository.delete(detail)
        securityEmails.paymentDetailsChanged(user, NotificationTexts.paymentDetailRemoved(detail.service))
    }

    /**
     * Someone else's, for a caller who can pay them now: both are active members, the caller owes the group and the
     * other person is owed. Whatever is missing, the refusal is the same, so it tells nothing about the person.
     * REPEATABLE READ: who is a member, both balances and the details all come from one snapshot.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun getForPayment(
        groupId: UUID,
        userId: UUID,
    ): List<PaymentDetailDTO> {
        val callerId = userService.getAuthenticatedUserId()
        val canPay =
            groupService.isActiveMember(groupId, callerId) &&
                groupService.isActiveMember(groupId, userId) &&
                balanceService.getDerivedBalance(groupId, callerId) < 0 &&
                balanceService.getDerivedBalance(groupId, userId) > 0
        if (!canPay) throw UnauthorizedException(NOT_ALLOWED)
        return findFor(userId)
    }

    private fun findFor(userId: UUID): List<PaymentDetailDTO> {
        val now = Instant.now()
        return paymentDetailRepository.findAllByUserIdOrderById(userId).map { it.toDTO(now) }
    }

    // Someone else's is not found, so its existence is not revealed
    private fun findOwn(
        id: UUID,
        userId: UUID,
    ): PaymentDetail = paymentDetailRepository.findByIdAndUserId(id, userId) ?: throw PaymentDetailNotFoundException(id)

    private fun PaymentDetail.values() = listOf(kind, service, number, accountName)

    // As the database keeps it
    private fun now(): Instant = Instant.now().truncatedTo(ChronoUnit.MICROS)

    private companion object {
        const val MAX_PER_PERSON = 5
        const val NOT_ALLOWED =
            "You can only see where someone gets paid while you owe money in this group and they are owed money in it."
    }
}
