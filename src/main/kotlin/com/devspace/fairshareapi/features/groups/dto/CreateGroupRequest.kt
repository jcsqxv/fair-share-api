package com.devspace.fairshareapi.features.groups.dto

import jakarta.validation.constraints.Future
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.LocalDate

data class CreateGroupRequest(
    @field:NotBlank
    @field:Size(min = 1, max = 80)
    val name: String,

    @field:Size(max = 300)
    val description: String?,

    @field:NotBlank
    @field:Size(min = 3, max = 3)
    val currency: String,

    @field:Future
    val endDate: LocalDate?
)
