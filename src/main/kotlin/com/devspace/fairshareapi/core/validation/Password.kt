package com.devspace.fairshareapi.core.validation

import jakarta.validation.Constraint
import jakarta.validation.ConstraintValidator
import jakarta.validation.ConstraintValidatorContext
import jakarta.validation.Payload
import kotlin.reflect.KClass

@Target(AnnotationTarget.FIELD, AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.RUNTIME)
@Constraint(validatedBy = [PasswordValidator::class])
annotation class Password(
    val message: String = "Password must be at least 8 characters, contain at least one letter and one digit",
    val groups: Array<KClass<*>> = [],
    val payload: Array<KClass<out Payload>> = []
)

class PasswordValidator : ConstraintValidator<Password, String> {

    // Regex Explanation:
    // ^                    : Start of string
    // (?=.*[a-zA-Z])       : At least one letter
    // (?=.*[0-9])          : At least one digit
    // (?=\S+$)             : No whitespace allowed
    // .{8,}                : At least 8 characters total
    // $                    : End of string
    private val passwordPattern = "^(?=.*[a-zA-Z])(?=.*[0-9])(?=\\S+$).{8,}$".toRegex()

    override fun isValid(value: String?, context: ConstraintValidatorContext): Boolean {
        // Let @NotBlank handle null/empty checks. If it's null, we ignore complexity.
        if (value == null) return true

        return passwordPattern.matches(value)
    }
}
