package com.devspace.fairshareapi.features.auth.controller

import com.devspace.fairshareapi.features.auth.dto.AuthResponse
import com.devspace.fairshareapi.features.auth.dto.LoginRequest
import com.devspace.fairshareapi.features.auth.dto.RegisterRequest
import com.devspace.fairshareapi.features.auth.service.AuthService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/v1/auth")
class AuthController(
    private val authService: AuthService
) {

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    fun register(@Valid @RequestBody request: RegisterRequest): AuthResponse {
        return authService.register(request)
    }

    @PostMapping("/login")
    fun login(@Valid @RequestBody request: LoginRequest): AuthResponse {
        return authService.login(request)
    }
}
