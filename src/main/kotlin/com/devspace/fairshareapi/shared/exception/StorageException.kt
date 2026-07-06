package com.devspace.fairshareapi.shared.exception

class StorageException(
    message: String,
) : RuntimeException(message)

class FileTooLargeException(
    val code: String = "FILE_TOO_LARGE",
    message: String = "File too large",
) : RuntimeException(message)

class UnsupportedFileTypeException(
    val code: String = "UNSUPPORTED_MEDIA_TYPE",
    message: String,
) : RuntimeException(message)
