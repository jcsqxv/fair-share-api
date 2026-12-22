package com.devspace.fairshareapi.shared.storage

import com.devspace.fairshareapi.shared.exception.UnsupportedFileTypeException
import com.devspace.fairshareapi.shared.storage.TestImages.LEAK
import com.devspace.fairshareapi.shared.storage.TestImages.containsText
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.awt.image.BufferedImage

/** Metadata is removed from uploads without touching the image data (FS-064). */
class ImageSanitizerTest {
    @Nested
    inner class Jpeg {
        @Test
        fun `GPS, EXIF, XMP, IPTC, comments, thumbnails and trailing data are removed`() {
            val clean = ImageSanitizer.jpeg(TestImages.jpegWithMetadata())

            assertThat(clean.containsText(LEAK)).isFalse()
            val markers = TestImages.jpegSegments(clean).map { it.first }
            assertThat(markers).doesNotContain(0xED, 0xFE)
            assertThat(clean.takeLast(2)).containsExactly(0xFF.toByte(), 0xD9.toByte())
        }

        @Test
        fun `the image is unchanged`() {
            val original = TestImages.jpeg()

            val clean = ImageSanitizer.jpeg(TestImages.jpegWithMetadata(orientation = null, icc = false))

            assertThat(clean).isEqualTo(original)
            assertSamePixels(TestImages.decode(original), TestImages.decode(clean))
        }

        @Test
        fun `a clean file comes out byte for byte the same`() {
            val original = TestImages.jpeg()
            assertThat(ImageSanitizer.jpeg(original)).isEqualTo(original)
        }

        @Test
        fun `the colour profile is kept`() {
            val clean = ImageSanitizer.jpeg(TestImages.jpegWithMetadata())

            val icc = TestImages.jpegSegments(clean).filter { it.first == 0xE2 }.map { it.second }
            assertThat(icc).hasSize(1)
            assertThat(icc[0].copyOfRange(14, icc[0].size)).isEqualTo(TestImages.ICC)
        }

        @Test
        fun `a sideways photo keeps only its orientation`() {
            val clean = ImageSanitizer.jpeg(TestImages.jpegWithMetadata(orientation = 6))

            val exif = TestImages.jpegSegments(clean).filter { it.first == 0xE1 }.map { it.second }
            assertThat(exif).hasSize(1)
            val tiff = exif[0].copyOfRange(6, exif[0].size)
            assertThat(exif[0].copyOfRange(0, 6)).isEqualTo("Exif\u0000\u0000".toByteArray())
            assertThat(TestImages.tagsIn(tiff)).containsExactly(0x0112)
            assertThat(TestImages.orientationIn(tiff)).isEqualTo(6)
            // JFIF stays first, then the new EXIF
            assertThat(TestImages.jpegSegments(clean).take(2).map { it.first }).containsExactly(0xE0, 0xE1)
        }

        @Test
        fun `an upright photo gets no EXIF`() {
            listOf(null, 1).forEach {
                val clean = ImageSanitizer.jpeg(TestImages.jpegWithMetadata(orientation = it))
                assertThat(TestImages.jpegSegments(clean).map { s -> s.first }).doesNotContain(0xE1)
            }
        }

        @Test
        fun `a little-endian EXIF block's orientation is read`() {
            val jpeg = TestImages.jpeg()
            val exif = TestImages.segment(0xE1, "Exif\u0000\u0000".toByteArray() + TestImages.exif(8, littleEndian = true))
            val clean = ImageSanitizer.jpeg(jpeg.copyOfRange(0, 2) + exif + jpeg.copyOfRange(2, jpeg.size))

            val tiff =
                TestImages
                    .jpegSegments(clean)
                    .first { it.first == 0xE1 }
                    .second
                    .let { it.copyOfRange(6, it.size) }
            assertThat(TestImages.orientationIn(tiff)).isEqualTo(8)
        }

        @Test
        fun `a broken EXIF block is dropped without failing the upload`() {
            val jpeg = TestImages.jpeg()
            val broken = TestImages.segment(0xE1, "Exif\u0000\u0000MM\u0000\u002A\u007F\u00FF\u00FF\u00FF".toByteArray(Charsets.ISO_8859_1))
            val clean = ImageSanitizer.jpeg(jpeg.copyOfRange(0, 2) + broken + jpeg.copyOfRange(2, jpeg.size))

            assertThat(clean).isEqualTo(jpeg)
        }

        @Test
        fun `a progressive JPEG with several scans and restart markers survives intact`() {
            val original = TestImages.jpeg()
            // Fake a second scan: an extra DHT and SOS with stuffed bytes and a restart marker before EOI
            val withoutEoi = original.copyOfRange(0, original.size - 2)
            val dht = TestImages.segment(0xC4, byteArrayOf(0x10) + ByteArray(16) { if (it == 0) 1 else 0 } + byteArrayOf(0))
            val scan =
                TestImages.segment(0xDA, byteArrayOf(1, 1, 0x00, 0, 0x3F, 0)) +
                    byteArrayOf(0x12, 0xFF.toByte(), 0x00, 0x34, 0xFF.toByte(), 0xD0.toByte(), 0x56, 0xFF.toByte(), 0xD9.toByte())
            val multiScan = withoutEoi + dht + scan

            assertThat(ImageSanitizer.jpeg(multiScan)).isEqualTo(multiScan)
        }

        @Test
        fun `damaged JPEGs are refused`() {
            val jpeg = TestImages.jpeg()
            val broken =
                listOf(
                    jpeg.copyOf(jpeg.size / 2),
                    jpeg.copyOf(20),
                    jpeg.copyOfRange(0, 2) + byteArrayOf(0x12, 0x34) + jpeg.copyOfRange(2, jpeg.size),
                    jpeg.copyOfRange(0, 2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0x7F, 0xFF.toByte()),
                    byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()),
                    byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()),
                )
            broken.forEach { assertThrows<UnsupportedFileTypeException> { ImageSanitizer.jpeg(it) } }
        }
    }

    @Nested
    inner class Png {
        @Test
        fun `eXIf, text, time, private chunks and trailing data are removed`() {
            val clean = ImageSanitizer.png(TestImages.pngWithMetadata())

            assertThat(clean.containsText(LEAK)).isFalse()
            val types = TestImages.pngChunks(clean).map { it.first }
            assertThat(types).doesNotContain("tEXt", "zTXt", "iTXt", "tIME", "prVt")
            assertThat(types.last()).isEqualTo("IEND")
        }

        @Test
        fun `the image is unchanged and the colour profile kept`() {
            val original = TestImages.png()

            val clean = ImageSanitizer.png(TestImages.pngWithMetadata(orientation = null))

            assertSamePixels(TestImages.decode(original), TestImages.decode(clean))
            val originalTypes = TestImages.pngChunks(original).map { it.first }
            assertThat(TestImages.pngChunks(clean).map { it.first }).isEqualTo(listOf("IHDR", "iCCP") + originalTypes.drop(1))
            assertThat(TestImages.pngChunks(clean).filter { it.first == "IDAT" }.map { it.second.toList() })
                .isEqualTo(TestImages.pngChunks(original).filter { it.first == "IDAT" }.map { it.second.toList() })
        }

        @Test
        fun `a clean file comes out byte for byte the same`() {
            val original = TestImages.png()
            assertThat(ImageSanitizer.png(original)).isEqualTo(original)
        }

        @Test
        fun `a sideways image keeps only its orientation, before the image data`() {
            val clean = ImageSanitizer.png(TestImages.pngWithMetadata(orientation = 6))

            val chunks = TestImages.pngChunks(clean)
            val exif = chunks.filter { it.first == "eXIf" }
            assertThat(exif).hasSize(1)
            assertThat(TestImages.tagsIn(exif[0].second)).containsExactly(0x0112)
            assertThat(TestImages.orientationIn(exif[0].second)).isEqualTo(6)
            assertThat(chunks.indexOfFirst { it.first == "eXIf" }).isLessThan(chunks.indexOfFirst { it.first == "IDAT" })
            TestImages.decode(clean)
        }

        @Test
        fun `damaged PNGs are refused`() {
            val png = TestImages.png()
            val badCrc = png.copyOf().also { it[29] = (it[29] + 1).toByte() }
            val unknownCritical = png.copyOfRange(0, 33) + TestImages.chunk("CRIT", byteArrayOf(1)) + png.copyOfRange(33, png.size)
            val noImage = png.copyOfRange(0, 33) + TestImages.chunk("IEND", ByteArray(0))
            val idatFirst = png.copyOfRange(0, 8) + png.copyOfRange(33, png.size)
            val broken = listOf(png.copyOf(png.size - 6), png.copyOf(20), badCrc, unknownCritical, noImage, idatFirst)

            broken.forEach { assertThrows<UnsupportedFileTypeException> { ImageSanitizer.png(it) } }
        }
    }

    @Nested
    inner class Webp {
        @ParameterizedTest
        @ValueSource(booleans = [false, true])
        fun `EXIF, XMP, unknown chunks and trailing data are removed and the header fixed`(lossless: Boolean) {
            val base = if (lossless) TestImages.webpLossless() else TestImages.webp()
            val clean = ImageSanitizer.webp(TestImages.webpWithMetadata(orientation = null, base = base))

            assertThat(clean.containsText(LEAK)).isFalse()
            val chunks = TestImages.webpChunks(clean)
            assertThat(chunks.map { it.first }).containsExactly("VP8X", "ICCP", if (lossless) "VP8L" else "VP8 ")
            assertThat(chunks[0].second[0].toInt()).isEqualTo(0x20)
            assertThat(chunks[1].second).isEqualTo(TestImages.ICC)
            assertThat(chunks[2].second).isEqualTo(TestImages.webpChunks(base)[0].second)
            assertThat(TestImages.le32(clean, 4)).isEqualTo(clean.size - 8)
        }

        @Test
        fun `a sideways image keeps only its orientation`() {
            val clean = ImageSanitizer.webp(TestImages.webpWithMetadata(orientation = 3))

            val chunks = TestImages.webpChunks(clean)
            assertThat(chunks.map { it.first }).containsExactly("VP8X", "ICCP", "VP8 ", "EXIF")
            assertThat(chunks[0].second[0].toInt()).isEqualTo(0x20 or 0x08)
            assertThat(TestImages.tagsIn(chunks[3].second)).containsExactly(0x0112)
            assertThat(TestImages.orientationIn(chunks[3].second)).isEqualTo(3)
            assertThat(TestImages.le32(clean, 4)).isEqualTo(clean.size - 8)
        }

        @Test
        fun `a clean file comes out byte for byte the same`() {
            listOf(TestImages.webp(), TestImages.webpLossless()).forEach {
                assertThat(ImageSanitizer.webp(it)).isEqualTo(it)
            }
        }

        @Test
        fun `damaged WebPs are refused`() {
            val webp = TestImages.webp()
            val tooBig = webp.copyOf().also { it[4] = 0x7F }
            val noImage = TestImages.riff(TestImages.riffChunk("EXIF", TestImages.exif()))
            val chunkPastEnd = TestImages.riff(TestImages.riffChunk("VP8 ", ByteArray(10)).copyOf(12))
            val broken = listOf(webp.copyOf(webp.size - 10), webp.copyOf(14), tooBig, noImage, chunkPastEnd)

            broken.forEach { assertThrows<UnsupportedFileTypeException> { ImageSanitizer.webp(it) } }
        }
    }

    private fun assertSamePixels(
        expected: BufferedImage,
        actual: BufferedImage,
    ) {
        assertThat(actual.width to actual.height).isEqualTo(expected.width to expected.height)
        for (x in 0 until expected.width) {
            for (y in 0 until expected.height) assertThat(actual.getRGB(x, y)).isEqualTo(expected.getRGB(x, y))
        }
    }
}
