package com.devspace.fairshareapi.users.controller

import com.devspace.fairshareapi.users.dto.UpdateAccountRequest
import com.devspace.fairshareapi.users.dto.UserDetailDTO
import com.devspace.fairshareapi.users.service.UserService
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/account")
class UserController(
    private val userService: UserService,
) {
    @GetMapping
    fun getAccountDetails(): UserDetailDTO = userService.getAccountDetails()

    @PatchMapping
    fun updateAccount(
        @Valid @RequestBody request: UpdateAccountRequest,
    ): UserDetailDTO = userService.updateAccount(request)
}
