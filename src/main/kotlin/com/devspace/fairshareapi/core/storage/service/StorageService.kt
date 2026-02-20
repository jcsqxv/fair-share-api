package com.devspace.fairshareapi.core.storage.service

import com.devspace.fairshareapi.core.exception.FileTooLargeException
import com.devspace.fairshareapi.core.exception.UnsupportedFileTypeException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.time.Duration
import java.util.*

@Service
class StorageService(
    private val s3Client: S3Client,
    private val s3Presigner: S3Presigner,

    @param:Value($$"${aws.s3.bucket}")
    private val s3Bucket: String,

    @param:Value($$"${aws.s3.presigned-url-expiry-minutes}")
    private val s3PresignedUrlExpiryMins: Long

) {
    companion object {
        private const val MAX_FILE_SIZE_MB: Long = 5
    }

    fun upload(file: MultipartFile, keyPrefix: String, groupId: UUID): String {
        val fileType = getFileType(file)
        validateFileSize(file.size)

        val key = "$keyPrefix/$groupId/${UUID.randomUUID()}.${fileType}"
        s3Client.putObject(
            { builder ->
                builder.bucket(s3Bucket)
                    .key(key)
                    .contentType(file.contentType ?: "application/octet-stream")

            },
            RequestBody.fromInputStream(file.inputStream, file.size)
        )
        return key
    }

    fun generatePresignedUrl(key: String): String {
        val presignedRequest = s3Presigner.presignGetObject { builder ->
            builder.getObjectRequest { req ->
                req.bucket(s3Bucket)
                    .key(key)
            }
                .signatureDuration(Duration.ofMinutes(s3PresignedUrlExpiryMins))
        }
        return presignedRequest.url().toString()
    }

    fun uploadAndGeneratePresignedUrl(file: MultipartFile, keyPrefix: String, groupId: UUID): String {
        val key = upload(file, keyPrefix, groupId)
        return generatePresignedUrl(key)
    }

    fun delete(key: String) {
        s3Client.deleteObject { builder ->
            builder.bucket(s3Bucket)
                .key(key)
        }
    }

    private fun getFileType(file: MultipartFile): String {
        return when (file.contentType) {
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> throw UnsupportedFileTypeException(message = "Only jpg, png and webp files are supported")
        }
    }

    private fun validateFileSize(fileSize: Long) {
        if (fileSize > MAX_FILE_SIZE_MB * 1024 * 1024)
            throw FileTooLargeException()
    }
}
