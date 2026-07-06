package com.devspace.fairshareapi.users.controller


import com.devspace.fairshareapi.users.dto.UpdateAccountRequest
import com.devspace.fairshareapi.users.dto.UserDetailDTO
import com.devspace.fairshareapi.users.service.UserService
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/v1/account")
class UserController(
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
