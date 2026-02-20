package com.devspace.fairshareapi.core.storage

import com.devspace.fairshareapi.core.storage.service.StorageService
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile
import java.util.*

@RestController
@RequestMapping("/api/v1")
class StorageController(
    private val storageService: StorageService
) {

    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/upload/proof")
    fun uploadProof(@RequestPart file: MultipartFile, @RequestParam groupId: UUID): Map<String, String> {
        val url = storageService.uploadAndGeneratePresignedUrl(file, "proofs", groupId)
        return mapOf("proofImageUrl" to url)
    }
}
