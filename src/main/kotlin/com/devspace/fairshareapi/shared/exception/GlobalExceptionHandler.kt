package com.devspace.fairshareapi.shared.exception

import com.devspace.fairshareapi.shared.logging.RequestReference
import com.devspace.fairshareapi.shared.logging.RequestReferenceFilter
import org.apache.tomcat.util.http.InvalidParameterException
import org.slf4j.LoggerFactory
import org.springframework.beans.TypeMismatchException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.authorization.AuthorizationDeniedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.WebRequest
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import org.springframework.web.multipart.support.MissingServletRequestPartException
import org.springframework.web.servlet.NoHandlerFoundException
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler
import org.springframework.web.servlet.resource.NoResourceFoundException

/**
 * Turns every error into `{"error": {code, message, details}}`. Errors Spring raises before a controller
 * runs (an unreadable body, an unknown path, a wrong method) come through [ResponseEntityExceptionHandler],
 * which gives each its proper 4xx status instead of leaving it to the 500 catch-all.
 */
@RestControllerAdvice
class GlobalExceptionHandler : ResponseEntityExceptionHandler() {
    private val log = LoggerFactory.getLogger(this::class.java)

    override fun handleMethodArgumentNotValid(
        ex: MethodArgumentNotValidException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val details =
            ex.bindingResult.fieldErrors.map {
                ErrorDetail(field = it.field, message = it.defaultMessage ?: "Invalid value")
            }
        return validationError(ex, headers, details)
    }

    override fun handleHttpMessageNotReadable(
        ex: HttpMessageNotReadableException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val detail = UnreadableBody.describe(ex)
        if (detail == null) {
            logClientError(HttpStatus.BAD_REQUEST, ex, "body is missing or is not valid JSON")
            return ResponseEntity.badRequest().headers(headers).body(
                ErrorResponse(ErrorBody(code = "VALIDATION_ERROR", message = UnreadableBody.NOT_JSON)),
            )
        }
        return validationError(ex, headers, listOf(detail))
    }

    override fun handleMissingServletRequestParameter(
        ex: MissingServletRequestParameterException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? = validationError(ex, headers, listOf(ErrorDetail(ex.parameterName, UnreadableBody.REQUIRED)))

    override fun handleMissingServletRequestPart(
        ex: MissingServletRequestPartException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? = validationError(ex, headers, listOf(ErrorDetail(ex.requestPartName, UnreadableBody.REQUIRED)))

    override fun handleTypeMismatch(
        ex: TypeMismatchException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val name = (ex as? MethodArgumentTypeMismatchException)?.name ?: ex.propertyName ?: "value"
        logClientError(HttpStatus.BAD_REQUEST, ex, "invalid value for '$name'")
        return ResponseEntity.badRequest().headers(headers).body(
            ErrorResponse(ErrorBody(code = "BAD_REQUEST", message = "Invalid value for parameter '$name'")),
        )
    }

    override fun handleMaxUploadSizeExceededException(
        ex: MaxUploadSizeExceededException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        logClientError(HttpStatus.CONTENT_TOO_LARGE, ex, "upload over ${ex.maxUploadSize} bytes")
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).headers(headers).body(
            ErrorResponse(ErrorBody(code = "FILE_TOO_LARGE", message = FileTooLargeException().message ?: "File too large")),
        )
    }

    /** A multipart body the server can't parse, such as one cut short; one over the size limit stays a 413. */
    @ExceptionHandler(MultipartException::class)
    fun handleUnreadableUpload(ex: MultipartException): ResponseEntity<ErrorResponse> {
        logClientError(HttpStatus.BAD_REQUEST, ex, "unreadable multipart body")
        return ResponseEntity.badRequest().body(
            ErrorResponse(ErrorBody(code = "INVALID_UPLOAD", message = "The upload could not be read. Send it as multipart/form-data.")),
        )
    }

    /** A parameter the server can't decode, such as `%zz`. Its message quotes the value, which can be a token. */
    @ExceptionHandler(InvalidParameterException::class)
    fun handleUnreadableParameter(ex: InvalidParameterException): ResponseEntity<ErrorResponse> {
        logClientError(HttpStatus.BAD_REQUEST, ex, "a parameter can't be decoded")
        return ResponseEntity.badRequest().body(
            ErrorResponse(ErrorBody(code = "BAD_REQUEST", message = RequestReferenceFilter.UNREADABLE_PARAMETER)),
        )
    }

    /** Every other error Spring raises itself: keep its status and headers (such as `Allow` on a 405). */
    override fun handleExceptionInternal(
        ex: Exception,
        body: Any?,
        headers: HttpHeaders,
        statusCode: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        if (statusCode.is5xxServerError) {
            log.error("Request failed: ${ex.message}", ex)
        } else {
            // An unknown path stays out of the log: a mistyped invite link's address holds a live code
            val unknownPath = ex is NoResourceFoundException || ex is NoHandlerFoundException
            logClientError(statusCode, ex, if (unknownPath) "no endpoint matches the path" else ex.message ?: "")
        }
        // The client accepts no format we can write an error in
        if (statusCode.value() == HttpStatus.NOT_ACCEPTABLE.value()) {
            return ResponseEntity.status(statusCode).headers(headers).build()
        }
        val (code, message) = describeStatus(statusCode)
        val reference = if (statusCode.value() == HttpStatus.INTERNAL_SERVER_ERROR.value()) RequestReference.current() else null
        return ResponseEntity.status(statusCode).headers(headers).body(
            ErrorResponse(ErrorBody(code = code, message = message, reference = reference)),
        )
    }

    private fun validationError(
        ex: Exception,
        headers: HttpHeaders,
        details: List<ErrorDetail>,
    ): ResponseEntity<Any> {
        logClientError(HttpStatus.BAD_REQUEST, ex, "invalid ${details.joinToString { it.field ?: "" }}")
        return ResponseEntity.badRequest().headers(headers).body(
            ErrorResponse(ErrorBody(code = "VALIDATION_ERROR", message = "Validation failed", details = details)),
        )
    }

    /** The caller's mistake: a warning without a stack trace, and never the request body. */
    private fun logClientError(
        status: HttpStatusCode,
        ex: Exception,
        reason: String,
    ) {
        log.warn("Client error {} ({}): {}", status.value(), ex.javaClass.simpleName, reason)
    }

    private fun describeStatus(status: HttpStatusCode): Pair<String, String> =
        when (status.value()) {
            404 -> {
                "NOT_FOUND" to "No endpoint matches this path."
            }

            405 -> {
                "METHOD_NOT_ALLOWED" to "This method is not allowed on this path."
            }

            415 -> {
                "UNSUPPORTED_MEDIA_TYPE" to "This content type is not supported. Send application/json."
            }

            else -> {
                val known = HttpStatus.resolve(status.value())
                (known?.name ?: "ERROR") to (known?.reasonPhrase ?: "The request could not be handled.")
            }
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

    @ExceptionHandler(AccountDeletionBlockedException::class)
    fun handleAccountDeletionBlocked(ex: AccountDeletionBlockedException): ResponseEntity<ErrorResponse> =
        ResponseEntity.badRequest().body(
            ErrorResponse(
                ErrorBody(
                    code = ex.code,
                    message = ex.message ?: "Account deletion blocked",
                    details = ex.blockers.map { ErrorDetail(field = it.groupId.toString(), message = it.reason) },
                ),
            ),
        )

    @ExceptionHandler(SettlementExceedsBalanceException::class)
    fun handleSettlementExceedsBalance(ex: SettlementExceedsBalanceException): ResponseEntity<ErrorResponse> =
        ResponseEntity.badRequest().body(
            ErrorResponse(
                ErrorBody(
                    code = ex.code,
                    message = ex.message ?: "Settlement exceeds balance",
                    details = listOf(ErrorDetail(field = "maximum", message = ex.maximum.toString())),
                ),
            ),
        )

    @ExceptionHandler(PhotoLimitReachedException::class)
    fun handlePhotoLimitReached(ex: PhotoLimitReachedException): ResponseEntity<ErrorResponse> =
        ResponseEntity.badRequest().body(
            ErrorResponse(
                ErrorBody(
                    code = ex.code,
                    message = ex.message ?: "Photo limit reached",
                    details = listOf(ErrorDetail(field = "maximum", message = ex.maximum.toString())),
                ),
            ),
        )

    @ExceptionHandler(BadRequestException::class)
    fun handleBadRequestExceptions(ex: BadRequestException): ResponseEntity<ErrorResponse> =
        ResponseEntity.badRequest().body(
            ErrorResponse(ErrorBody(code = ex.code, message = ex.message ?: "Bad Request")),
        )

    @ExceptionHandler(IdempotencyKeyReusedException::class)
    fun handleIdempotencyKeyReused(ex: IdempotencyKeyReusedException): ResponseEntity<ErrorResponse> =
        ResponseEntity.unprocessableContent().body(
            ErrorResponse(ErrorBody(code = ex.code, message = ex.message ?: "Idempotency key reused")),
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

    @ExceptionHandler(FreshSignInRequiredException::class)
    fun handleFreshSignInRequired(ex: FreshSignInRequiredException): ResponseEntity<ErrorResponse> =
        ResponseEntity.status(HttpStatus.FORBIDDEN).body(
            ErrorResponse(ErrorBody(code = ex.code, message = ex.message ?: "Sign in again")),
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
        log.error("Unhandled exception: ${ex.message}", ex)
        return ResponseEntity.internalServerError().body(
            ErrorResponse(
                ErrorBody(
                    code = "INTERNAL_SERVER_ERROR",
                    message = "An unexpected error occurred",
                    reference = RequestReference.current(),
                ),
            ),
        )
    }
}
