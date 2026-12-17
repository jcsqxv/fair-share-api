package com.devspace.fairshareapi.shared

import com.devspace.fairshareapi.shared.exception.InvalidSortException
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort

object PageableSanitizer {
    /**
     * Sanitizes an incoming Pageable for use in native queries, where sort
     * properties are written into the SQL ORDER BY clause:
     * - caps page size
     * - maps each sort property to its column via [allowedSorts]; any property
     *   not in the map is rejected with [InvalidSortException], so client input
     *   never reaches the SQL as a column name
     * - appends [tiebreakerColumn] as a final sort key if not already present, to guarantee
     *   stable pagination when the primary sort column has duplicate values
     */
    fun sanitize(
        pageable: Pageable,
        allowedSorts: Map<String, String>,
        maxPageSize: Int = 100,
        tiebreakerColumn: String? = "created_at",
        tiebreakerDirection: Sort.Direction = Sort.Direction.DESC,
    ): Pageable {
        val effectiveSize = minOf(pageable.pageSize, maxPageSize)

        val mappedOrders =
            pageable.sort
                .map { order ->
                    val columnName = allowedSorts[order.property] ?: throw InvalidSortException(allowedSorts.keys)
                    Sort.Order(order.direction, columnName)
                }.toMutableList()

        if (tiebreakerColumn != null && mappedOrders.none { it.property == tiebreakerColumn }) {
            mappedOrders.add(Sort.Order(tiebreakerDirection, tiebreakerColumn))
        }

        return PageRequest.of(pageable.pageNumber, effectiveSize, Sort.by(mappedOrders))
    }
}
