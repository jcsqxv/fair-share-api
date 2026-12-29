package com.devspace.fairshareapi.paymentdetails.repository

import com.devspace.fairshareapi.paymentdetails.domain.PaymentDetail
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface PaymentDetailRepository : JpaRepository<PaymentDetail, UUID> {
    /** In the order they were added, as ids grow with time. */
    fun findAllByUserIdOrderById(userId: UUID): List<PaymentDetail>

    fun findByIdAndUserId(
        id: UUID,
        userId: UUID,
    ): PaymentDetail?

    fun countByUserId(userId: UUID): Int
}
