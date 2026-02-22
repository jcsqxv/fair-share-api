package com.devspace.fairshareapi.features.account.controller

import com.devspace.fairshareapi.features.account.dto.ChangePasswordRequest
import com.devspace.fairshareapi.features.account.dto.SetPasswordRequest
import com.devspace.fairshareapi.features.account.dto.UpdateAccountRequest
import com.devspace.fairshareapi.features.account.dto.UserDetailDTO
import com.devspace.fairshareapi.features.account.service.UserService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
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

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun setPassword(@Valid @RequestBody request: SetPasswordRequest) {
        userService.setPassword(request)
    }

    @PatchMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun changePassword(@Valid @RequestBody request: ChangePasswordRequest) {
        userService.changePassword(request)
    }

}
