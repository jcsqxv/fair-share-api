package com.devspace.fairshareapi.shared.storage

import com.devspace.fairshareapi.shared.exception.FileTooLargeException
import com.devspace.fairshareapi.shared.exception.UnsupportedFileTypeException
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import java.time.Duration
import java.util.UUID

@Service
class StorageService(
    private val s3Client: S3Client,
    private val s3Presigner: S3Presigner,
    @param:Value($$"${aws.s3.bucket}")
    private val s3Bucket: String,
    @param:Value($$"${aws.s3.presigned-url-expiry-minutes}")
    private val s3PresignedUrlExpiryMins: Long,
) {
    companion object {
        private const val MAX_FILE_SIZE_MB: Long = 5
    }

    /**
     * Stores an image and returns its key, `{kind's folder}/{ownerId}/{random}.{ext}`. The folder comes
     * from [kind], never from the caller, so no request can choose where a file goes (R6).
     */
    fun upload(
        file: MultipartFile,
        kind: ImageKind,
        ownerId: UUID,
    ): String {
        validateFileSize(file.size)
        val imageType = detectImageType(file)
        // Never store what the client sent as is: it may carry the GPS position where a photo was taken
        val clean = imageType.sanitize(file.bytes)

        val key = "${kind.folder}/$ownerId/${UUID.randomUUID()}.${imageType.extension}"
        s3Client.putObject(
            { builder ->
                builder
                    .bucket(s3Bucket)
                    .key(key)
                    .contentType(imageType.contentType)
            },
            RequestBody.fromBytes(clean),
        )
        return key
    }

    fun generatePresignedUrl(key: String): String {
        val presignedRequest =
            s3Presigner.presignGetObject { builder ->
                builder
                    .getObjectRequest { req ->
                        req
                            .bucket(s3Bucket)
                            .key(key)
                    }.signatureDuration(Duration.ofMinutes(s3PresignedUrlExpiryMins))
            }
        return presignedRequest.url().toString()
    }

    fun delete(key: String) {
        s3Client.deleteObject { builder ->
            builder
                .bucket(s3Bucket)
                .key(key)
        }
    }

    /**
     * Identifies the image type from the file's leading bytes. The client's
     * `Content-Type` header and file name are ignored: both can be forged.
     */
    private fun detectImageType(file: MultipartFile): ImageType {
        val header = file.inputStream.use { it.readNBytes(ImageType.MAX_SIGNATURE_LENGTH) }
        return ImageType.entries.firstOrNull { it.matches(header) }
            ?: throw UnsupportedFileTypeException(message = "Only jpg, png and webp files are supported")
    }

    private fun validateFileSize(fileSize: Long) {
        if (fileSize > MAX_FILE_SIZE_MB * 1024 * 1024) {
            throw FileTooLargeException()
        }
    }
}

/** What an image is for; each kind has its own folder, keyed by its owner (a user or a group). */
enum class ImageKind(
    val folder: String,
) {
    AVATAR("avatars"),
    EXPENSE_PHOTO("expense-photos"),
    RECEIPT("receipts"),
    PAYMENT_PROOF("payment-proofs"),
    SETTLEMENT_PROOF("settlement-proofs"),
}

private enum class ImageType(
    val extension: String,
    val contentType: String,
) {
    // FF D8 FF
    JPEG("jpg", "image/jpeg") {
        override fun matches(header: ByteArray) = header.startsWith(0xFF, 0xD8, 0xFF)

        override fun sanitize(bytes: ByteArray) = ImageSanitizer.jpeg(bytes)
    },

    // 89 'P' 'N' 'G' \r \n 1A \n
    PNG("png", "image/png") {
        override fun matches(header: ByteArray) = header.startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        override fun sanitize(bytes: ByteArray) = ImageSanitizer.png(bytes)
    },

    // 'R' 'I' 'F' 'F' <4-byte size> 'W' 'E' 'B' 'P'
    WEBP("webp", "image/webp") {
        override fun matches(header: ByteArray) =
            header.size >= 12 &&
                header.startsWith(0x52, 0x49, 0x46, 0x46) &&
                header.copyOfRange(8, 12).startsWith(0x57, 0x45, 0x42, 0x50)

        override fun sanitize(bytes: ByteArray) = ImageSanitizer.webp(bytes)
    },
    ;

    abstract fun matches(header: ByteArray): Boolean

    /** Removes metadata; throws for a file whose structure doesn't parse. */
    abstract fun sanitize(bytes: ByteArray): ByteArray

    companion object {
        const val MAX_SIGNATURE_LENGTH = 12
    }
}

private fun ByteArray.startsWith(vararg signature: Int): Boolean =
    size >= signature.size && signature.indices.all { this[it] == signature[it].toByte() }
