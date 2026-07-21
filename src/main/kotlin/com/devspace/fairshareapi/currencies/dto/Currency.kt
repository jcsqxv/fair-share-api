package com.devspace.fairshareapi.currencies.dto

import java.time.LocalDate

data class Currency(
    val code: String,
    val name: String,
    val endDate: LocalDate,
)
