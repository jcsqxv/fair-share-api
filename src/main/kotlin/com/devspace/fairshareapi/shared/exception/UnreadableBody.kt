package com.devspace.fairshareapi.shared.exception

import org.springframework.http.converter.HttpMessageNotReadableException
import tools.jackson.core.JacksonException
import tools.jackson.core.exc.InputCoercionException
import tools.jackson.core.exc.StreamReadException
import tools.jackson.databind.exc.InvalidFormatException
import tools.jackson.databind.exc.InvalidNullException
import tools.jackson.databind.exc.MismatchedInputException
import java.time.temporal.Temporal
import java.util.UUID

/**
 * Says which field of an unreadable JSON body is wrong, in words a client can show, without the parser's
 * own message: that can quote the body and names internal classes.
 */
internal object UnreadableBody {
    const val NOT_JSON = "The request body is missing or is not valid JSON."
    const val REQUIRED = "This field is required."
    private const val NOT_VALID = "This value is not valid."

    /** The field and what is wrong with it, or null when the body is missing or is not JSON at all. */
    fun describe(ex: HttpMessageNotReadableException): ErrorDetail? {
        val cause = ex.cause as? JacksonException ?: return null
        // A syntax error, but not a number too large for its field, which is a bad value
        if (cause is StreamReadException && cause !is InputCoercionException) return null

        val field =
            if (cause is InvalidNullException) {
                fieldPath(cause, cause.propertyName?.simpleName)
            } else {
                fieldPath(cause, null)
            } ?: return null

        val message =
            when (cause) {
                is InvalidNullException -> REQUIRED
                is InvalidFormatException -> invalidValue(cause.targetType)
                is MismatchedInputException -> invalidValue(cause.targetType)
                else -> NOT_VALID
            }
        return ErrorDetail(field = field, message = message)
    }

    private fun invalidValue(type: Class<*>?): String =
        when {
            type == null -> NOT_VALID
            type.isEnum -> "Must be one of: ${type.enumConstants.joinToString(", ")}."
            type == UUID::class.java -> "Must be a valid UUID."
            Temporal::class.java.isAssignableFrom(type) -> "Must be a date as YYYY-MM-DD."
            else -> NOT_VALID
        }

    /** `splits[1].amount`: the path Jackson followed, plus [lastProperty] when it isn't on the path yet. */
    private fun fieldPath(
        ex: JacksonException,
        lastProperty: String?,
    ): String? {
        val parts = ex.path.map { if (it.propertyName != null) it.propertyName else "[${it.index}]" }.toMutableList()
        if (!lastProperty.isNullOrEmpty() && parts.lastOrNull() != lastProperty) parts += lastProperty
        if (parts.isEmpty()) return null
        return parts.fold("") { path, part -> if (part.startsWith("[") || path.isEmpty()) path + part else "$path.$part" }
    }
}
