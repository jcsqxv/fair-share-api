package com.devspace.fairshareapi.features.account.dto

import com.devspace.fairshareapi.core.exception.BusinessRuleException
import com.devspace.fairshareapi.core.validation.Password
import jakarta.validation.constraints.NotBlank

data class ChangePasswordRequest(
    @field:NotBlank
    val currentPassword: String,

    @field:NotBlank
    @field:Password
    val newPassword: String,
) {
    fun validate() {
        if (currentPassword.trim() == newPassword.trim()) {
            throw BusinessRuleException("New password must be different from current password")
        }
    }
}
