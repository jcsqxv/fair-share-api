package com.devspace.fairshareapi.shared.validation

import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import kotlin.reflect.KClass

/**
 * Text people type is shown to others, in the app and in emails. A one-line value, such as a title or a
 * name, takes no control characters at all, line breaks and Unicode line separators included. Text meant
 * to span lines, such as notes, takes line breaks and tabs but no other control character.
 */
object Text {
    private const val LINE_SEPARATOR = 0x2028
    private const val PARAGRAPH_SEPARATOR = 0x2029
    private val LINE_BREAKS_AND_TABS = setOf('\n'.code, '\r'.code, '\t'.code)
    private val BREAKING = Regex("[\\p{Cc}\\u2028\\u2029]+")

    fun isSingleLine(value: String): Boolean =
        value.codePoints().noneMatch { Character.isISOControl(it) || it == LINE_SEPARATOR || it == PARAGRAPH_SEPARATOR }

    fun hasNoControlCharacters(value: String): Boolean =
        value.codePoints().noneMatch { Character.isISOControl(it) && it !in LINE_BREAKS_AND_TABS }

    /** [value] on one line: each run of control characters or line separators becomes a space. */
    fun oneLine(value: String): String = value.replace(BREAKING, " ").trim()
}

@Target(AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
@Constraint(validatedBy = [SingleLineValidator::class])
annotation class SingleLine(
    val message: String = "Must be one line, without control characters.",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)

@Target(AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
@MustBeDocumented
@Constraint(validatedBy = [NoControlCharactersValidator::class])
annotation class NoControlCharacters(
    val message: String = "Must not contain control characters other than line breaks and tabs.",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = [],
)

class SingleLineValidator : ConstraintValidator<SingleLine, String> {
    override fun isValid(
        value: String?,
        context: ConstraintValidatorContext,
    ): Boolean = value == null || Text.isSingleLine(value)
}

class NoControlCharactersValidator : ConstraintValidator<NoControlCharacters, String> {
    override fun isValid(
        value: String?,
        context: ConstraintValidatorContext,
    ): Boolean = value == null || Text.hasNoControlCharacters(value)
}
