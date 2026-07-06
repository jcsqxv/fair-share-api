package com.devspace.fairshareapi.shared

import java.util.*
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid

object UUIDv7 {
    @OptIn(ExperimentalUuidApi::class)
    fun randomUUID(): UUID {
        return Uuid.generateV7().toJavaUuid()
    }
}
