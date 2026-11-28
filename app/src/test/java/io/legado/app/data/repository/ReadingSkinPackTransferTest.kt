package io.legado.app.data.repository

import io.legado.app.domain.model.skin.BuiltInReadingSkins
import io.legado.app.domain.model.skin.ReadingSkinArtPlacement
import io.legado.app.domain.model.skin.ReadingSkinMediaKind
import io.legado.app.domain.model.skin.ReadingSkinParticleDensity
import io.legado.app.domain.model.skin.ReadingSkinParticlePreset
import io.legado.app.domain.model.skin.ReadingSkinTriggerMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ReadingSkinPackTransferTest {

    private val minimalPng = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
    )

    private val minimalGif = byteArrayOf(
        'G'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(),
        '8'.code.toByte(), '9'.code.toByte(), 'a'.code.toByte(),
        0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00,
    )

    private val minimalMp4 = byteArrayOf(
        0x00, 0x00, 0x00, 0x18,
        'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
        'm'.code.toByte(), 'p'.code.toByte(), '4'.code.toByte(), '2'.code.toByte(),
    )

    @Test
    fun magicDetectionDistinguishesStaticAnimatedAndVideoMedia() {
        assertEquals(
            ReadingSkinPackTransfer.DetectedMedia(ReadingSkinMediaKind.StaticImage, "png"),
            ReadingSkinPackTransfer.detectMediaByMagic(minimalPng),
        )
        assertEquals(
            ReadingSkinPackTransfer.DetectedMedia(ReadingSkinMediaKind.AnimatedImage, "gif"),
            ReadingSkinPackTransfer.detectMediaByMagic(minimalGif),
        )
        assertEquals(
            ReadingSkinPackTransfer.DetectedMedia(ReadingSkinMediaKind.LoopVideo, "mp4"),
            ReadingSkinPackTransfer.detectMediaByMagic(minimalMp4),
        )
        assertNull(ReadingSkinPackTransfer.detectMediaByMagic("plain text payload".toByteArray()))
    }

    @Test
    fun exportAndDecodeRoundTripsCustomAnimatedSkinWithAssets() {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "skin_pack_test_${System.nanoTime()}")
        tempDir.mkdirs()
        try {
            val dayGif = File(tempDir, "day.gif").apply { writeBytes(minimalGif) }
            val skin = BuiltInReadingSkins.jadeBamboo.copy(
                id = "custom_test_1",
                name = "自定义翠竹",
                isBuiltIn = false,
                mediaKind = ReadingSkinMediaKind.AnimatedImage,
                dayMediaFile = "day.gif",
                artPlacement = ReadingSkinArtPlacement.TopRight,
                artOpacity = 0.45f,
                particlePreset = ReadingSkinParticlePreset.BambooLeaves,
                particleDensity = ReadingSkinParticleDensity.Medium,
                triggerMode = ReadingSkinTriggerMode.ChapterStartOnly,
                chapterFlourishSeconds = 10,
            )

            val zipBytes = ReadingSkinPackTransfer.exportToBytes(
                skin = skin,
                dayMediaFile = dayGif,
            )
            val decoded = ReadingSkinPackTransfer.decodeFromBytes(
                zipBytes = zipBytes,
                existingNames = setOf("自定义翠竹"),
            )

            assertFalse(decoded.skin.isBuiltIn)
            assertEquals("自定义翠竹 (2)", decoded.skin.name)
            assertEquals(ReadingSkinMediaKind.AnimatedImage, decoded.skin.mediaKind)
            assertEquals("day.gif", decoded.dayMediaFileName)
            assertNotNull(decoded.dayMediaBytes)
            assertTrue(minimalGif.contentEquals(decoded.dayMediaBytes))
            assertEquals(ReadingSkinParticleDensity.Medium, decoded.skin.particleDensity)
            assertEquals(10, decoded.skin.chapterFlourishSeconds)
            assertEquals(skin.dayPalette, decoded.skin.dayPalette)
            assertEquals(skin.nightPalette, decoded.skin.nightPalette)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun decodeRejectsPlainZipWithoutManifest() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("readme.txt"))
            zip.write("not a skin pack".toByteArray())
            zip.closeEntry()
        }
        try {
            ReadingSkinPackTransfer.decodeFromBytes(out.toByteArray())
            fail("Expected IOException for ZIP without skin_manifest.json")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains(ReadingSkinPackTransfer.MANIFEST_ENTRY))
        }
    }

    @Test
    fun decodeRejectsZipSlipTraversalEntry() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("../evil.png"))
            zip.write(minimalPng)
            zip.closeEntry()
        }
        try {
            ReadingSkinPackTransfer.decodeFromBytes(out.toByteArray())
            fail("Expected IOException for Zip-Slip path traversal")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("Zip-Slip"))
        }
    }

    @Test
    fun decodeRejectsOversizedPayload() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("skin_manifest.json"))
            zip.write("{}".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("assets/big.png"))
            zip.write(ByteArray(4096))
            zip.closeEntry()
        }
        try {
            ReadingSkinPackTransfer.decodeFromBytes(out.toByteArray(), maxTotalBytes = 512L)
            fail("Expected IOException when uncompressed size exceeds maxTotalBytes")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("上限"))
        }
    }
}
