package com.devspace.fairshareapi.shared

/** What people type into a search box, as a pattern for SQL's LIKE. */
object SearchPattern {
    const val MAX_LENGTH = 100

    /**
     * A pattern that matches [query] anywhere in a text, or null when there is nothing to search for. `%`, `_` and
     * `\` are escaped, so they stand for themselves. For any case, compare `lower(column) LIKE lower(:pattern)`.
     */
    fun containing(query: String?): String? {
        val text = query?.trim()?.ifEmpty { null } ?: return null
        return "%" + text.replace(SPECIAL) { "\\" + it.value } + "%"
    }

    private val SPECIAL = Regex("""[\\%_]""")
}
