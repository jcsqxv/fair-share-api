package com.devspace.fairshareapi.shared.storage

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.multipart.MultipartFile
import java.util.UUID

/**
 * Replaces or removes a stored image without leaving files behind. The upload happens before the
 * transaction, so no database connection or lock waits on storage. If the save fails, the new file is
 * deleted; the old one is deleted only once the new key is committed.
 */
@Component
class ImageUploads(
    private val storageService: StorageService,
    private val transactionTemplate: TransactionTemplate,
) {
    private val logger = LoggerFactory.getLogger(this::class.java)

    /** Uploads [file], then runs [save] in a transaction with its key; [save] returns the old key and the result. */
    fun <T : Any> replace(
        file: MultipartFile,
        kind: ImageKind,
        ownerId: UUID,
        save: (newKey: String) -> Pair<String?, T>,
    ): T {
        val newKey = storageService.upload(file, kind, ownerId)
        val (oldKey, result) =
            try {
                transactionTemplate.execute { save(newKey) }!!
            } catch (ex: Exception) {
                deleteQuietly(newKey)
                throw ex
            }
        oldKey?.let(::deleteQuietly)
        return result
    }

    /** Runs [clear] in a transaction; it returns the key it cleared, whose file is then deleted. */
    fun remove(clear: () -> String?) {
        val oldKey = transactionTemplate.execute { clear() }
        oldKey?.let(::deleteQuietly)
    }

    /**
     * Deletes [keys] once the current transaction commits, so a rolled-back change keeps its files.
     * Outside a transaction they are deleted straight away.
     */
    fun deleteAfterCommit(keys: Collection<String>) {
        if (keys.isEmpty()) return
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            keys.forEach(::deleteQuietly)
            return
        }
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() = keys.forEach(::deleteQuietly)
            },
        )
    }

    /** A leftover file wastes storage but harms no one, so a failed delete never fails the request. */
    private fun deleteQuietly(key: String) {
        try {
            storageService.delete(key)
        } catch (ex: Exception) {
            logger.warn("Could not delete image {}: {}", key, ex.message)
        }
    }
}
