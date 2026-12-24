package com.devspace.fairshareapi.users.controller

import com.devspace.fairshareapi.users.dto.UpdateAccountRequest
import com.devspace.fairshareapi.users.dto.UserDetailDTO
import com.devspace.fairshareapi.users.service.AccountDeletionService
import com.devspace.fairshareapi.users.service.UserService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PostMapping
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
     * Deletes the account at once (FS-055): refused with ACCOUNT_DELETION_BLOCKED while any group
     * would block leaving it; otherwise the person is anonymised and their login's tokens stop working.
     */
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteAccount() = accountDeletionService.deleteAccount()

    @GetMapping
    fun getAccountDetails(): UserDetailDTO = userService.getAccountDetails()

    @PatchMapping
    fun updateAccount(
        @Valid @RequestBody request: UpdateAccountRequest,
    ): UserDetailDTO = userService.updateAccount(request)

    /** A JPEG, PNG or WebP of up to 5 MB, sent as the multipart part `file`. */
    @PostMapping("/avatar", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun uploadAvatar(
        @RequestPart file: MultipartFile,
    ): UserDetailDTO = userService.uploadAvatar(file)

    @DeleteMapping("/avatar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteAvatar() = userService.deleteAvatar()
}
