package com.devspace.fairshareapi.shared

import com.devspace.fairshareapi.shared.validation.SingleLine
import io.swagger.v3.oas.annotations.Parameter
import jakarta.validation.constraints.Size

/** A search on a list that has no filter class of its own to hold it. */
data class SearchRequest(
    @field:Parameter(description = "Any part of the text, in any case. Empty means no search.")
    @field:SingleLine
    @field:Size(max = SearchPattern.MAX_LENGTH, message = "A search can't be longer than 100 characters.")
    val q: String? = null,
)
