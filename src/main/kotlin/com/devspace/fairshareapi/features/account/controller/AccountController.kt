package com.devspace.fairshareapi.features.account.controller

import com.devspace.fairshareapi.features.account.dto.UpdateAccountRequest
import com.devspace.fairshareapi.features.account.dto.UserDetailDTO
import com.devspace.fairshareapi.features.account.service.UserService
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/v1/account")
class AccountController(
    private val userService: UserService
) {

    @GetMapping
    fun getAccountDetails(): UserDetailDTO {
        return userService.getAccountDetails()
    }

    @PatchMapping
    fun updateAccount(@Valid @RequestBody request: UpdateAccountRequest): UserDetailDTO {
        return userService.updateAccount(request)
    }
}
