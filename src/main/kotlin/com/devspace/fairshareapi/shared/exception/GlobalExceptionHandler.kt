package com.devspace.fairshareapi.shared.exception

import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.authorization.AuthorizationDeniedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

@RestControllerAdvice
class GlobalExceptionHandler {
    private val logger = LoggerFactory.getLogger(this::class.java)

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidationException(ex: MethodArgumentNotValidException): ResponseEntity<ErrorResponse> {
        val details =
            ex.bindingResult.fieldErrors.map {
                ErrorDetail(field = it.field, message = it.defaultMessage ?: "Invalid value")
            }
        return ResponseEntity.badRequest().body(
            ErrorResponse(ErrorBody(code = "VALIDATION_ERROR", message = "Validation failed", details = details)),
        )
    }

    @ExceptionHandler(
        InvalidTokenException::class,
        InvalidCredentialsException::class,
    )
    fun handleUnauthorizedException(ex: RuntimeException): ResponseEntity<ErrorResponse> =
        ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(
            ErrorResponse(ErrorBody(code = "UNAUTHORIZED", message = ex.message ?: "Unauthorized action")),
        )

    @ExceptionHandler(EntityNotFoundException::class)
    fun handleEntityNotFoundException(ex: EntityNotFoundException): ResponseEntity<ErrorResponse> =
        ResponseEntity.status(HttpStatus.NOT_FOUND).body(
            ErrorResponse(ErrorBody(code = ex.code, message = ex.message ?: "Resource not found")),
        )

    @ExceptionHandler(EntityExistsException::class)
    fun handleEntityExistsException(ex: EntityExistsException): ResponseEntity<ErrorResponse> =
        ResponseEntity.status(HttpStatus.CONFLICT).body(
            ErrorResponse(ErrorBody(code = ex.code, message = ex.message ?: "Resource already exists")),
        )

    @ExceptionHandler(UnsettledBalanceException::class)
    fun handleUnsettledBalanceException(ex: UnsettledBalanceException): ResponseEntity<ErrorResponse> =
        ResponseEntity.badRequest().body(
            ErrorResponse(
                ErrorBody(
                    code = ex.code,
                    message = ex.message ?: "Unsettled balance",
                    details = listOf(ErrorDetail(field = "balance", message = ex.balance.toString())),
                ),
            ),
        )

    @ExceptionHandler(BadRequestException::class)
    fun handleBadRequestExceptions(ex: BadRequestException): ResponseEntity<ErrorResponse> =
        ResponseEntity.badRequest().body(
            ErrorResponse(ErrorBody(code = ex.code, message = ex.message ?: "Bad Request")),
        )

    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun handleArgumentTypeException(ex: MethodArgumentTypeMismatchException): ResponseEntity<ErrorResponse> =
        ResponseEntity.badRequest().body(
            ErrorResponse(ErrorBody(code = "BAD_REQUEST", message = "Invalid value for parameter '${ex.name}'")),
        )

    @ExceptionHandler(FileTooLargeException::class)
    fun handleFileTooLargeException(ex: FileTooLargeException): ResponseEntity<ErrorResponse> =
        ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(
            ErrorResponse(ErrorBody(code = ex.code, message = ex.message ?: "File too large")),
        )

    @ExceptionHandler(AccessDeniedException::class, AuthorizationDeniedException::class, UnauthorizedException::class)
    fun handleAccessDeniedException(ex: Exception): ResponseEntity<ErrorResponse> =
        ResponseEntity.status(HttpStatus.FORBIDDEN).body(
            ErrorResponse(ErrorBody(code = "ACCESS_DENIED", message = ex.message ?: "Access denied")),
        )

    @ExceptionHandler(UnsupportedFileTypeException::class)
    fun handleUnsupportedFileTypeException(ex: UnsupportedFileTypeException): ResponseEntity<ErrorResponse> =
        ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).body(
            ErrorResponse(ErrorBody(code = ex.code, message = ex.message ?: "Unsupported media type")),
        )

    @ExceptionHandler(ServiceUnavailableException::class)
    fun handleServiceUnavailableException(ex: ServiceUnavailableException): ResponseEntity<ErrorResponse> =
        ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(
            ErrorResponse(ErrorBody(code = ex.code, message = ex.message ?: "Service unavailable")),
        )

    @ExceptionHandler(
        Exception::class,
        StorageException::class,
    )
    fun handleGenericException(ex: Exception): ResponseEntity<ErrorResponse> {
        logger.error("Unhandled exception: ${ex.message}", ex)
        return ResponseEntity.internalServerError().body(
            ErrorResponse(ErrorBody(code = "INTERNAL_SERVER_ERROR", message = "An unexpected error occurred")),
        )
    }
}
