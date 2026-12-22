package com.devspace.fairshareapi.shared.storage

import com.devspace.fairshareapi.shared.exception.UnsupportedFileTypeException
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/**
 * Removes metadata from uploaded images (FS-064): EXIF (GPS position, device, time, the embedded preview),
 * XMP, IPTC, comments, text and anything after the image's end. Only sections that draw the image are
 * kept, copied byte for byte, so the image is never re-encoded and loses no quality. Anything unknown is
 * dropped. A photo stored sideways keeps a new EXIF block with only its orientation, so it still shows
 * upright. A file whose structure doesn't parse is refused.
 */
internal object ImageSanitizer {
    private const val DAMAGED = "The file is damaged or not a valid JPEG, PNG or WebP image."

    private const val ORIENTATION_TAG = 0x0112

    // --- JPEG ---

    private const val SOI = 0xD8
    private const val EOI = 0xD9
    private const val SOS = 0xDA
    private const val APP0 = 0xE0
    private const val APP1 = 0xE1
    private const val APP2 = 0xE2
    private const val APP14 = 0xEE
    private const val APP15 = 0xEF
    private const val COM = 0xFE
    private val EXIF_HEADER = "Exif\u0000\u0000".toByteArray()

    /** Keeps JFIF, the ICC colour profile, the Adobe colour marker and the image itself. */
    fun jpeg(bytes: ByteArray): ByteArray {
        if (bytes.size < 4 || u8(bytes, 0) != 0xFF || u8(bytes, 1) != SOI) damaged()
        val kept = mutableListOf<ByteArray>()
        var orientation: Int? = null
        var jfifIndex = -1
        var scanned = false
        var pos = 2

        while (true) {
            if (pos + 2 > bytes.size || u8(bytes, pos) != 0xFF) damaged()
            while (pos + 1 < bytes.size && u8(bytes, pos + 1) == 0xFF) pos++ // fill bytes
            if (pos + 2 > bytes.size) damaged()
            val marker = u8(bytes, pos + 1)

            if (marker == EOI) {
                if (!scanned) damaged()
                kept += bytes.copyOfRange(pos, pos + 2) // anything after the end is dropped
                break
            }
            if (marker == 0x01 || marker in 0xD0..0xD7) {
                kept += bytes.copyOfRange(pos, pos + 2)
                pos += 2
                continue
            }
            if (pos + 4 > bytes.size) damaged()
            val length = u16(bytes, pos + 2)
            val end = pos + 2 + length
            if (length < 2 || end > bytes.size) damaged()
            val payloadStart = pos + 4

            when {
                marker == SOS -> {
                    val scanEnd = endOfScan(bytes, end)
                    kept += bytes.copyOfRange(pos, scanEnd)
                    scanned = true
                    pos = scanEnd
                    continue
                }

                marker == APP0 && startsWith(bytes, payloadStart, end, "JFIF\u0000") -> {
                    if (jfifIndex < 0) jfifIndex = kept.size
                    kept += bytes.copyOfRange(pos, end)
                }

                marker == APP2 && startsWith(bytes, payloadStart, end, "ICC_PROFILE\u0000") -> {
                    kept += bytes.copyOfRange(pos, end)
                }

                marker == APP14 && startsWith(bytes, payloadStart, end, "Adobe") -> {
                    kept += bytes.copyOfRange(pos, end)
                }

                marker == APP1 && startsWith(bytes, payloadStart, end, "Exif\u0000\u0000") -> {
                    orientation = orientation ?: readOrientation(bytes, payloadStart + 6, end)
                }

                marker in APP0..APP15 || marker == COM -> {
                    Unit // metadata: dropped
                }

                else -> {
                    kept += bytes.copyOfRange(pos, end) // tables and frame headers
                }
            }
            pos = end
        }

        if (orientation != null) {
            val exif = EXIF_HEADER + orientationTiff(orientation)
            val segment = byteArrayOf(0xFF.toByte(), APP1.toByte()) + be16(exif.size + 2) + exif
            kept.add(jfifIndex + 1, segment)
        }
        return join(listOf(bytes.copyOfRange(0, 2)) + kept)
    }

    /**
     * Finds where the entropy-coded data after an SOS header ends: at the first marker that is not a
     * stuffed 0x00 or a restart marker.
     */
    private fun endOfScan(
        bytes: ByteArray,
        start: Int,
    ): Int {
        var i = start
        while (i + 1 < bytes.size) {
            if (u8(bytes, i) == 0xFF) {
                val next = u8(bytes, i + 1)
                when {
                    next == 0x00 || next in 0xD0..0xD7 -> i += 2
                    next == 0xFF -> i += 1
                    else -> return i
                }
            } else {
                i++
            }
        }
        damaged()
    }

    // --- PNG ---

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    // The image, transparency, colour (including HDR) and animation; everything else is dropped
    private val PNG_KEPT =
        setOf(
            "IHDR",
            "PLTE",
            "IDAT",
            "IEND",
            "tRNS",
            "cHRM",
            "gAMA",
            "iCCP",
            "sBIT",
            "sRGB",
            "bKGD",
            "pHYs",
            "cICP",
            "mDCV",
            "mDCv",
            "cLLI",
            "cLLi",
            "acTL",
            "fcTL",
            "fdAT",
        )

    fun png(bytes: ByteArray): ByteArray {
        if (bytes.size < 8 || !bytes.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)) damaged()
        val kept = mutableListOf<Pair<String, ByteArray>>()
        var orientation: Int? = null
        var pos = 8

        while (true) {
            if (pos + 12 > bytes.size) damaged()
            val length = u32(bytes, pos)
            if (length < 0 || length > bytes.size - pos - 12) damaged()
            val type = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            val dataStart = pos + 8
            val chunk = bytes.copyOfRange(pos, dataStart + length + 4)
            val crc = CRC32().apply { update(bytes, pos + 4, 4 + length) }.value
            if (crc != (u32(bytes, dataStart + length).toLong() and 0xFFFFFFFFL)) damaged()
            if (kept.isEmpty() && type != "IHDR") damaged()

            when {
                type in PNG_KEPT -> kept += type to chunk

                type == "eXIf" -> orientation = orientation ?: readOrientation(bytes, dataStart, dataStart + length)

                type[0].isUpperCase() -> damaged()

                // an unknown critical chunk: the image can't be drawn without it
                else -> Unit // metadata: dropped
            }
            pos = dataStart + length + 4
            if (type == "IEND") break // anything after the end is dropped
        }
        if (kept.none { it.first == "IDAT" }) damaged()

        if (orientation != null) {
            val tiff = orientationTiff(orientation)
            val type = "eXIf".toByteArray()
            val crc = CRC32().apply { update(type + tiff) }.value.toInt()
            kept.add(kept.indexOfFirst { it.first == "IDAT" }, "eXIf" to be32(tiff.size) + type + tiff + be32(crc))
        }
        return join(listOf(PNG_SIGNATURE) + kept.map { it.second })
    }

    // --- WebP ---

    private val WEBP_KEPT = setOf("VP8X", "VP8 ", "VP8L", "ALPH", "ANIM", "ANMF", "ICCP")
    private val WEBP_IMAGE = setOf("VP8 ", "VP8L", "ANMF")
    private const val VP8X_EXIF = 0x08
    private const val VP8X_XMP = 0x04

    fun webp(bytes: ByteArray): ByteArray {
        if (bytes.size < 12) damaged()
        val riffSize = le32(bytes, 4)
        if (riffSize < 4 || riffSize > bytes.size - 8) damaged()
        val end = 8 + riffSize // anything after the RIFF is dropped
        val kept = mutableListOf<Pair<String, ByteArray>>()
        var orientation: Int? = null
        var pos = 12

        while (pos < end) {
            if (pos + 8 > end) damaged()
            val fourcc = String(bytes, pos, 4, Charsets.ISO_8859_1)
            val size = le32(bytes, pos + 4)
            val dataStart = pos + 8
            if (size < 0 || size > end - dataStart) damaged()
            val dataEnd = dataStart + size

            when (fourcc) {
                in WEBP_KEPT -> {
                    kept += fourcc to bytes.copyOfRange(dataStart, dataEnd)
                }

                "EXIF" -> {
                    val tiffStart = if (startsWith(bytes, dataStart, dataEnd, "Exif\u0000\u0000")) dataStart + 6 else dataStart
                    orientation = orientation ?: readOrientation(bytes, tiffStart, dataEnd)
                }

                else -> {
                    Unit
                } // metadata: dropped
            }
            pos = minOf(dataEnd + (size and 1), end)
        }
        if (kept.none { it.first in WEBP_IMAGE }) damaged()

        val vp8x = kept.indexOfFirst { it.first == "VP8X" }
        if (vp8x >= 0) {
            val header = kept[vp8x].second.copyOf()
            if (header.isEmpty()) damaged()
            var flags = header[0].toInt() and (VP8X_EXIF or VP8X_XMP).inv()
            // An EXIF chunk is only allowed in the extended format, which a sideways photo always has
            if (orientation != null) {
                flags = flags or VP8X_EXIF
                kept += "EXIF" to orientationTiff(orientation)
            }
            header[0] = flags.toByte()
            kept[vp8x] = "VP8X" to header
        }

        val body = join(kept.map { (fourcc, data) -> riffChunk(fourcc, data) })
        return "RIFF".toByteArray() + le32(body.size + 4) + "WEBP".toByteArray() + body
    }

    // --- EXIF orientation ---

    /** The orientation (2–8) in a TIFF block's first directory; 1 (upright), missing or unreadable is null. */
    private fun readOrientation(
        bytes: ByteArray,
        start: Int,
        end: Int,
    ): Int? {
        if (end - start < 8) return null
        val littleEndian =
            when (String(bytes, start, 2, Charsets.ISO_8859_1)) {
                "II" -> true
                "MM" -> false
                else -> return null
            }

        fun u16At(offset: Int): Int? =
            (start + offset).takeIf { offset >= 0 && it + 2 <= end }?.let {
                if (littleEndian) u8(bytes, it) or (u8(bytes, it + 1) shl 8) else u16(bytes, it)
            }

        fun u32At(offset: Int): Long? =
            (start + offset).takeIf { offset >= 0 && it + 4 <= end }?.let {
                val value = if (littleEndian) le32(bytes, it) else u32(bytes, it)
                value.toLong() and 0xFFFFFFFFL
            }

        if (u16At(2) != 42) return null
        val ifd = u32At(4)?.takeIf { it <= end - start }?.toInt() ?: return null
        val count = u16At(ifd) ?: return null
        for (i in 0 until count) {
            val entry = ifd + 2 + i * 12
            val tag = u16At(entry) ?: return null
            if (tag == ORIENTATION_TAG) {
                if (u16At(entry + 2) != 3) return null // must be a SHORT
                return u16At(entry + 8)?.takeIf { it in 2..8 }
            }
        }
        return null
    }

    /** A big-endian TIFF block holding only an orientation. */
    private fun orientationTiff(orientation: Int): ByteArray =
        "MM".toByteArray() + be16(42) + be32(8) + // header, first directory at 8
            be16(1) + // one entry
            be16(ORIENTATION_TAG) + be16(3) + be32(1) + be16(orientation) + be16(0) + // SHORT, count 1, value
            be32(0) // no further directory

    // --- bytes ---

    private fun damaged(): Nothing = throw UnsupportedFileTypeException(message = DAMAGED)

    private fun riffChunk(
        fourcc: String,
        data: ByteArray,
    ): ByteArray {
        val pad = if (data.size % 2 == 1) byteArrayOf(0) else ByteArray(0)
        return fourcc.toByteArray(Charsets.ISO_8859_1) + le32(data.size) + data + pad
    }

    private fun startsWith(
        bytes: ByteArray,
        start: Int,
        end: Int,
        prefix: String,
    ): Boolean {
        val expected = prefix.toByteArray(Charsets.ISO_8859_1)
        return end - start >= expected.size && expected.indices.all { bytes[start + it] == expected[it] }
    }

    private fun join(parts: List<ByteArray>): ByteArray =
        ByteArrayOutputStream(parts.sumOf { it.size }).apply { parts.forEach { write(it) } }.toByteArray()

    private fun u8(
        bytes: ByteArray,
        at: Int,
    ) = bytes[at].toInt() and 0xFF

    private fun u16(
        bytes: ByteArray,
        at: Int,
    ) = (u8(bytes, at) shl 8) or u8(bytes, at + 1)

    private fun u32(
        bytes: ByteArray,
        at: Int,
    ) = (u8(bytes, at) shl 24) or (u8(bytes, at + 1) shl 16) or (u8(bytes, at + 2) shl 8) or u8(bytes, at + 3)

    private fun le32(
        bytes: ByteArray,
        at: Int,
    ) = u8(bytes, at) or (u8(bytes, at + 1) shl 8) or (u8(bytes, at + 2) shl 16) or (u8(bytes, at + 3) shl 24)

    private fun be16(value: Int) = byteArrayOf((value shr 8).toByte(), value.toByte())

    private fun be32(value: Int) = byteArrayOf((value shr 24).toByte(), (value shr 16).toByte(), (value shr 8).toByte(), value.toByte())

    private fun le32(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte())
}
