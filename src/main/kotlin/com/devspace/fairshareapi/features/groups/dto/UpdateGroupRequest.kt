package com.devspace.fairshareapi.features.groups.dto

import jakarta.validation.constraints.Future
import jakarta.validation.constraints.Size
import java.time.LocalDate

data class UpdateGroupRequest(
    @field:Size(min = 1, max = 80)
    val name: String?,

    @field:Size(max = 300)
    val description: String?,

    @field:Future
    val endDate: LocalDate?
)
