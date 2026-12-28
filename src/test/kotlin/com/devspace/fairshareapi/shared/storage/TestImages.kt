package com.devspace.fairshareapi.shared.storage

import java.awt.color.ColorSpace
import java.awt.color.ICC_Profile
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater
import javax.imageio.ImageIO

/**
 * Valid sample images made in code, and the metadata a phone adds to them. Everything that must not survive
 * stripping contains [LEAK], so a test can search the output for it. No sample comes from a real camera.
 */
object TestImages {
    const val LEAK = "LEAKY"

    val ICC: ByteArray = ICC_Profile.getInstance(ColorSpace.CS_sRGB).data

    private val pixels: BufferedImage by lazy {
        BufferedImage(16, 8, BufferedImage.TYPE_INT_RGB).apply {
            for (x in 0 until width) {
                for (y in 0 until height) setRGB(x, y, (x * 16 shl 16) or (y * 32 shl 8) or 0x80)
            }
        }
    }

    fun jpeg(): ByteArray = encode("jpg")

    fun png(): ByteArray = encode("png")

    /** A simple-format WebP (one `VP8 ` chunk), made once with cwebp from a synthetic gradient. */
    fun webp(): ByteArray = resource("gradient-lossy.webp")

    /** A simple-format lossless WebP (one `VP8L` chunk). */
    fun webpLossless(): ByteArray = resource("gradient-lossless.webp")

    fun decode(bytes: ByteArray): BufferedImage = ImageIO.read(bytes.inputStream()) ?: error("Not decodable")

    /**
     * A TIFF block as phones write it: the camera make, optionally an orientation, and a GPS position,
     * big-endian ("MM") or little-endian ("II").
     */
    fun exif(
        orientation: Int? = null,
        littleEndian: Boolean = false,
    ): ByteArray {
        val order = if (littleEndian) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val make = "$LEAK-PHONE\u0000".toByteArray()
        val entries = if (orientation != null) 3 else 2
        val ifd0Size = 2 + entries * 12 + 4
        val makeOffset = 8 + ifd0Size
        val gpsOffset = makeOffset + make.size
        val gpsSize = 2 + 2 * 12 + 4
        val latitudeOffset = gpsOffset + gpsSize
        val buffer = ByteBuffer.allocate(latitudeOffset + 24).order(order)

        buffer.put((if (littleEndian) "II" else "MM").toByteArray()).putShort(42).putInt(8)
        buffer.putShort(entries.toShort())
        buffer
            .putShort(0x010F)
            .putShort(2)
            .putInt(make.size)
            .putInt(makeOffset)
        if (orientation != null) {
            buffer
                .putShort(0x0112)
                .putShort(3)
                .putInt(1)
                .putShort(orientation.toShort())
                .putShort(0)
        }
        buffer
            .putShort(0x8825.toShort())
            .putShort(4)
            .putInt(1)
            .putInt(gpsOffset)
        buffer.putInt(0)
        buffer.put(make)
        // GPS IFD: latitude ref "N" and latitude 5° 33' 0" (Accra)
        buffer.putShort(2)
        buffer
            .putShort(0x0001)
            .putShort(2)
            .putInt(2)
            .put('N'.code.toByte())
            .put(0)
            .putShort(0)
        buffer
            .putShort(0x0002)
            .putShort(5)
            .putInt(3)
            .putInt(latitudeOffset)
        buffer.putInt(0)
        listOf(5, 33, 0).forEach { buffer.putInt(it).putInt(1) }
        return buffer.array()
    }

    fun xmp(): ByteArray = """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF>$LEAK-XMP</rdf:RDF></x:xmpmeta>""".toByteArray()

    /** Adds EXIF, XMP, IPTC, a comment, a JFXX thumbnail, optionally an ICC profile, and data after the image. */
    fun jpegWithMetadata(
        orientation: Int? = 6,
        icc: Boolean = true,
        trailer: Boolean = true,
    ): ByteArray {
        val jpeg = jpeg()
        val app0End = 2 + 2 + u16(jpeg, 4)
        val inserted = ByteArrayOutputStream()
        inserted.write(segment(0xE1, "Exif\u0000\u0000".toByteArray() + exif(orientation)))
        inserted.write(segment(0xE1, "http://ns.adobe.com/xap/1.0/\u0000".toByteArray() + xmp()))
        inserted.write(segment(0xED, "Photoshop 3.0\u0000$LEAK-IPTC".toByteArray()))
        inserted.write(segment(0xE0, "JFXX\u0000$LEAK-THUMBNAIL".toByteArray()))
        inserted.write(segment(0xE2, "MPF\u0000$LEAK-MPF".toByteArray()))
        if (icc) inserted.write(segment(0xE2, "ICC_PROFILE\u0000".toByteArray() + byteArrayOf(1, 1) + ICC))
        inserted.write(segment(0xFE, "$LEAK-COMMENT".toByteArray()))
        val end = if (trailer) "$LEAK-TRAILER".toByteArray() else ByteArray(0)
        return jpeg.copyOfRange(0, app0End) + inserted.toByteArray() + jpeg.copyOfRange(app0End, jpeg.size) + end
    }

    /** Adds eXIf, text chunks, a time stamp, an unknown ancillary chunk, an ICC profile, and data after IEND. */
    fun pngWithMetadata(
        orientation: Int? = 6,
        trailer: Boolean = true,
    ): ByteArray {
        val png = png()
        val ihdrEnd = 8 + 12 + 13
        val deflater =
            Deflater().apply {
                setInput(ICC)
                finish()
            }
        val compressed = ByteArray(ICC.size + 64).let { it.copyOf(deflater.deflate(it)) }
        val inserted = ByteArrayOutputStream()
        inserted.write(chunk("iCCP", "sRGB\u0000".toByteArray() + byteArrayOf(0) + compressed))
        inserted.write(chunk("eXIf", exif(orientation)))
        inserted.write(chunk("tEXt", "Comment\u0000$LEAK-TEXT".toByteArray()))
        inserted.write(chunk("zTXt", "Author\u0000".toByteArray() + byteArrayOf(0) + deflate("$LEAK-ZTEXT".toByteArray())))
        inserted.write(chunk("iTXt", "XML:com.adobe.xmp\u0000\u0000\u0000\u0000\u0000".toByteArray() + xmp()))
        inserted.write(chunk("tIME", byteArrayOf(0x07, 0xEA.toByte(), 12, 22, 10, 30, 0)))
        inserted.write(chunk("prVt", "$LEAK-PRIVATE".toByteArray()))
        val end = if (trailer) "$LEAK-TRAILER".toByteArray() else ByteArray(0)
        return png.copyOfRange(0, ihdrEnd) + inserted.toByteArray() + png.copyOfRange(ihdrEnd, png.size) + end
    }

    /** Wraps a simple WebP in the extended format with ICC, EXIF, XMP and an unknown chunk, plus data after the RIFF. */
    fun webpWithMetadata(
        orientation: Int? = 6,
        base: ByteArray = webp(),
        trailer: Boolean = true,
    ): ByteArray {
        val image = base.copyOfRange(12, base.size)
        val (width, height) = webpSize(base)
        val vp8x =
            ByteBuffer
                .allocate(10)
                .order(ByteOrder.LITTLE_ENDIAN)
                .put((0x20 or 0x08 or 0x04).toByte())
                .put(ByteArray(3))
                .put(u24(width - 1))
                .put(u24(height - 1))
                .array()
        val body =
            riffChunk("VP8X", vp8x) + riffChunk("ICCP", ICC) + image + riffChunk("EXIF", exif(orientation, littleEndian = true)) +
                riffChunk("XMP ", xmp()) + riffChunk("LEAK", "$LEAK-UNKNOWN".toByteArray())
        val end = if (trailer) "$LEAK-TRAILER".toByteArray() else ByteArray(0)
        return riff(body) + end
    }

    /** RIFF chunks after the WEBP header, as fourcc → data. */
    fun webpChunks(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val end = 8 + le32(bytes, 4)
        val chunks = mutableListOf<Pair<String, ByteArray>>()
        var pos = 12
        while (pos + 8 <= end) {
            val size = le32(bytes, pos + 4)
            chunks += String(bytes, pos, 4) to bytes.copyOfRange(pos + 8, pos + 8 + size)
            pos += 8 + size + (size and 1)
        }
        return chunks
    }

    /** PNG chunks after the signature, as type → data. */
    fun pngChunks(bytes: ByteArray): List<Pair<String, ByteArray>> {
        val chunks = mutableListOf<Pair<String, ByteArray>>()
        var pos = 8
        while (pos + 12 <= bytes.size) {
            val size = be32(bytes, pos)
            chunks += String(bytes, pos + 4, 4) to bytes.copyOfRange(pos + 8, pos + 8 + size)
            pos += 12 + size
        }
        return chunks
    }

    /** JPEG marker segments before the first scan, as marker → payload (without the length). */
    fun jpegSegments(bytes: ByteArray): List<Pair<Int, ByteArray>> {
        val segments = mutableListOf<Pair<Int, ByteArray>>()
        var pos = 2
        while (pos + 4 <= bytes.size && bytes[pos] == 0xFF.toByte()) {
            val marker = bytes[pos + 1].toInt() and 0xFF
            val length = u16(bytes, pos + 2)
            segments += marker to bytes.copyOfRange(pos + 4, pos + 2 + length)
            if (marker == 0xDA) break
            pos += 2 + length
        }
        return segments
    }

    /** The orientation in a TIFF block, if its first directory has one. */
    fun orientationIn(tiff: ByteArray): Int? {
        val order = if (tiff[0] == 'I'.code.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val buffer = ByteBuffer.wrap(tiff).order(order)
        val ifd = buffer.getInt(4)
        val count = buffer.getShort(ifd).toInt()
        return (0 until count)
            .map { ifd + 2 + it * 12 }
            .firstOrNull { buffer.getShort(it).toInt() == 0x0112 }
            ?.let { buffer.getShort(it + 8).toInt() }
    }

    /** Tags in a TIFF block's first directory. */
    fun tagsIn(tiff: ByteArray): List<Int> {
        val order = if (tiff[0] == 'I'.code.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val buffer = ByteBuffer.wrap(tiff).order(order)
        val ifd = buffer.getInt(4)
        return (0 until buffer.getShort(ifd).toInt()).map { buffer.getShort(ifd + 2 + it * 12).toInt() and 0xFFFF }
    }

    fun ByteArray.containsText(text: String): Boolean = String(this, Charsets.ISO_8859_1).contains(text)

    fun chunk(
        type: String,
        data: ByteArray,
    ): ByteArray {
        val crc = CRC32().apply { update(type.toByteArray() + data) }.value.toInt()
        return ByteBuffer.allocate(4).putInt(data.size).array() + type.toByteArray() + data +
            ByteBuffer.allocate(4).putInt(crc).array()
    }

    fun riffChunk(
        fourcc: String,
        data: ByteArray,
    ): ByteArray {
        val pad = if (data.size % 2 == 1) byteArrayOf(0) else ByteArray(0)
        return fourcc.toByteArray() + le(data.size) + data + pad
    }

    fun riff(body: ByteArray): ByteArray = "RIFF".toByteArray() + le(body.size + 4) + "WEBP".toByteArray() + body

    fun segment(
        marker: Int,
        payload: ByteArray,
    ): ByteArray = byteArrayOf(0xFF.toByte(), marker.toByte(), ((payload.size + 2) shr 8).toByte(), (payload.size + 2).toByte()) + payload

    private fun webpSize(simple: ByteArray): Pair<Int, Int> {
        val (fourcc, data) = webpChunks(simple).first()
        return when (fourcc) {
            "VP8 " -> {
                (le16(data, 6) and 0x3FFF) to (le16(data, 8) and 0x3FFF)
            }

            "VP8L" -> {
                val bits = le32(data, 1)
                ((bits and 0x3FFF) + 1) to (((bits shr 14) and 0x3FFF) + 1)
            }

            else -> {
                error("Not a simple WebP")
            }
        }
    }

    private fun encode(format: String): ByteArray = ByteArrayOutputStream().also { ImageIO.write(pixels, format, it) }.toByteArray()

    private fun deflate(data: ByteArray): ByteArray {
        val deflater =
            Deflater().apply {
                setInput(data)
                finish()
            }
        return ByteArray(data.size + 64).let { it.copyOf(deflater.deflate(it)) }
    }

    private fun resource(name: String): ByteArray =
        TestImages::class.java.getResourceAsStream("/images/$name")?.use { it.readAllBytes() } ?: error("Missing $name")

    private fun u16(
        bytes: ByteArray,
        at: Int,
    ) = ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)

    private fun be32(
        bytes: ByteArray,
        at: Int,
    ) = ByteBuffer.wrap(bytes, at, 4).int

    private fun le16(
        bytes: ByteArray,
        at: Int,
    ) = (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

    fun le32(
        bytes: ByteArray,
        at: Int,
    ) = ByteBuffer.wrap(bytes, at, 4).order(ByteOrder.LITTLE_ENDIAN).int

    private fun le(value: Int) =
        ByteBuffer
            .allocate(4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(value)
            .array()

    private fun u24(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte())
}
