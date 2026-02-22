package com.devspace.fairshareapi.features.account.controller

import com.devspace.fairshareapi.features.account.dto.UserDetailDTO
import com.devspace.fairshareapi.features.account.service.UserService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/account")
class AccountController(
    private val userService: UserService
) {

    @GetMapping
    fun getAccountDetails(): UserDetailDTO {
        return userService.getAccountDetails()
    }
}
