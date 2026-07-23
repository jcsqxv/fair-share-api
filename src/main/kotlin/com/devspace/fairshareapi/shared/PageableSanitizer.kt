package com.devspace.fairshareapi.shared

import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort

object PageableSanitizer {
    private val CAMEL_CASE_REGEX = Regex("([a-z])([A-Z])")

    /**
     * Sanitizes an incoming Pageable for use in native queries:
     * - caps page size
     * - maps camelCase properties to snake_case columns via [propertyToColumn],
     *   falling back to automatic camelCase->snake_case conversion for anything not in the map
     * - appends [tiebreakerColumn] as a final sort key if not already present, to guarantee
     *   stable pagination when the primary sort column has duplicate values
     */
    fun sanitize(
        pageable: Pageable,
        propertyToColumn: Map<String, String> = emptyMap(),
        maxPageSize: Int = 100,
        tiebreakerColumn: String? = "created_at",
        tiebreakerDirection: Sort.Direction = Sort.Direction.DESC,
    ): Pageable {
        val effectiveSize = minOf(pageable.pageSize, maxPageSize)

        val mappedOrders =
            pageable.sort
                .map { order ->
                    val columnName =
                        propertyToColumn[order.property]
                            ?: order.property.replace(CAMEL_CASE_REGEX, "$1_$2").lowercase()
                    Sort.Order(order.direction, columnName)
                }.toMutableList()

        if (tiebreakerColumn != null && mappedOrders.none { it.property == tiebreakerColumn }) {
            mappedOrders.add(Sort.Order(tiebreakerDirection, tiebreakerColumn))
        }

        return PageRequest.of(pageable.pageNumber, effectiveSize, Sort.by(mappedOrders))
    }
}
