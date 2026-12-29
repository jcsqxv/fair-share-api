package com.devspace.fairshareapi.users.controller

import com.devspace.fairshareapi.users.dto.AccountDeletionDTO
import com.devspace.fairshareapi.users.dto.UpdateAccountRequest
import com.devspace.fairshareapi.users.dto.UserDetailDTO
import com.devspace.fairshareapi.users.service.AccountDeletionService
import com.devspace.fairshareapi.users.service.UserService
import io.swagger.v3.oas.annotations.Operation
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

@RestController
@RequestMapping("/api/v1/account")
class UserController(
    private val userService: UserService,
    private val accountDeletionService: AccountDeletionService,
) {
    /**
     * Deletes the account at once: refused with ACCOUNT_DELETION_BLOCKED while any group
     * would block leaving it; otherwise the person is anonymised and their login's tokens stop working.
     */
    @Operation(
        description =
            "Deletes the account at once, and then what the person signs in with. Needs an access token of someone who has " +
                "just signed in, by default at most 5 minutes ago by its `auth_time`, which a refreshed token keeps. Otherwise " +
                "`403 FRESH_SIGN_IN_REQUIRED`, and `400 ACCOUNT_DELETION_BLOCKED` while a group isn't settled, with the groups " +
                "in `details`. After either, nothing is deleted.",
    )
    @DeleteMapping
    fun deleteAccount(
        @AuthenticationPrincipal token: Jwt,
    ): AccountDeletionDTO = accountDeletionService.deleteAccount(token)

    @GetMapping
    fun getAccountDetails(): UserDetailDTO = userService.getAccountDetails()

    @PatchMapping
    fun updateAccount(
        @Valid @RequestBody request: UpdateAccountRequest,
    ): UserDetailDTO = userService.updateAccount(request)

    @Operation(
        description =
            "Marks a tour or hint as seen by the caller, listed in `seen` on their account. The name has 1 to 40 " +
                "lowercase letters, digits and hyphens (`INVALID_SEEN_NAME`), and an account has at most 50 " +
                "(`SEEN_LIMIT_REACHED`). Marking one again changes nothing. Nothing marks one as unseen.",
    )
    @PutMapping("/seen/{name}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun markSeen(
        @PathVariable name: String,
    ) = userService.markSeen(name)

    /** A JPEG, PNG or WebP of up to 5 MB, sent as the multipart part `file`. */
    @PostMapping("/avatar", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun uploadAvatar(
        @RequestPart file: MultipartFile,
    ): UserDetailDTO = userService.uploadAvatar(file)

    @DeleteMapping("/avatar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteAvatar() = userService.deleteAvatar()
}
