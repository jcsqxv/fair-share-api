package com.devspace.fairshareapi.currencies.dto

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate

data class Currency(
    val code: String,
    val name: String,
    val endDate: LocalDate,
    @field:Schema(
        description =
            "How many decimals the API counts this currency's amounts in: 2 for GHS, so 1050 is 10.50; 0 for JPY; 3 for KWD. " +
                "Use this rather than a browser's or library's own figure, which can differ (HUF is 2 here).",
    )
    val decimals: Int,
)
