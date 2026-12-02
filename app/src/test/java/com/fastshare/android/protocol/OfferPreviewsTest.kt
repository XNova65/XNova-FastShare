package com.fastshare.android.protocol

import java.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A preview is only a hint: anything odd about one is dropped, and never fails the offer it came with. */
class OfferPreviewsTest {
    /** The smallest thing that reads as a JPEG of [width] x [height]: start marker, a frame header, end marker. */
    private fun jpeg(width: Int = 200, height: Int = 150, padding: Int = 0): ByteArray {
        val frame = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xE0.toByte(), 0x00, 0x04, 0x00, 0x00,                    // a short APP0 segment, skipped
            0xFF.toByte(), 0xC0.toByte(), 0x00, 0x0B, 0x08,
            (height shr 8).toByte(), height.toByte(), (width shr 8).toByte(), width.toByte(),
            0x01, 0x01, 0x11, 0x00,
        )
        return frame + ByteArray(padding) + byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    }

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    private val offered = listOf("IMG_1.jpg", "IMG_2.jpg", "clip.mp4", "IMG_4.jpg", "notes.txt")

    @Test
    fun aGoodPreviewIsKept() {
        val picture = jpeg()
        val kept = OfferPreviews.accept(listOf("IMG_1.jpg" to b64(picture)), offered)
        assertEquals(1, kept.size)
        assertEquals("IMG_1.jpg", kept[0].name)
        assertArrayEquals(picture, kept[0].jpeg)
    }

    @Test
    fun notBase64IsDropped() {
        assertTrue(OfferPreviews.accept(listOf("IMG_1.jpg" to "this is not base64!"), offered).isEmpty())
        // Line breaks inside are not accepted either: senders write it on one line.
        val wrapped = Base64.getMimeEncoder().encodeToString(jpeg(padding = 200))
        assertTrue(OfferPreviews.accept(listOf("IMG_1.jpg" to wrapped), offered).isEmpty())
    }

    @Test
    fun anythingThatIsNotAJpegIsDropped() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(40)
        assertTrue(OfferPreviews.accept(listOf("IMG_1.jpg" to b64(png)), offered).isEmpty())
        assertTrue(OfferPreviews.accept(listOf("IMG_1.jpg" to ""), offered).isEmpty())
    }

    @Test
    fun aPreviewOverFortyEightKilobytesIsDropped() {
        val big = jpeg(padding = OfferPreviews.MAX_BYTES)
        assertTrue(big.size > OfferPreviews.MAX_BYTES)
        assertTrue(OfferPreviews.accept(listOf("IMG_1.jpg" to b64(big)), offered).isEmpty())
        val justFits = jpeg(padding = OfferPreviews.MAX_BYTES - jpeg().size)
        assertEquals(OfferPreviews.MAX_BYTES, justFits.size)
        assertEquals(1, OfferPreviews.accept(listOf("IMG_1.jpg" to b64(justFits)), offered).size)
    }

    @Test
    fun aPictureLargerThan256PixelsOrWithNoSizeIsDropped() {
        assertTrue(OfferPreviews.accept(listOf("IMG_1.jpg" to b64(jpeg(width = 257))), offered).isEmpty())
        assertTrue(OfferPreviews.accept(listOf("IMG_1.jpg" to b64(jpeg(height = 4000))), offered).isEmpty())
        assertTrue(OfferPreviews.accept(listOf("IMG_1.jpg" to b64(jpeg(width = 0))), offered).isEmpty())
        // Starts like a JPEG but never says how big it is.
        val headless = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        assertTrue(OfferPreviews.accept(listOf("IMG_1.jpg" to b64(headless)), offered).isEmpty())
        assertEquals(1, OfferPreviews.accept(listOf("IMG_1.jpg" to b64(jpeg(256, 256))), offered).size)
    }

    @Test
    fun aPreviewForAFileThatIsNotOfferedIsDropped() {
        assertTrue(OfferPreviews.accept(listOf("secret.jpg" to b64(jpeg())), offered).isEmpty())
        assertTrue(OfferPreviews.accept(listOf(null to b64(jpeg())), offered).isEmpty())
    }

    @Test
    fun onlyTheFirstThreeAreLookedAt() {
        val four = listOf("IMG_1.jpg", "IMG_2.jpg", "clip.mp4", "IMG_4.jpg").map { it to b64(jpeg()) }
        assertEquals(listOf("IMG_1.jpg", "IMG_2.jpg", "clip.mp4"), OfferPreviews.accept(four, offered).map { it.name })
    }

    @Test
    fun oneBadPreviewDoesNotLoseTheOthers() {
        val kept = OfferPreviews.accept(listOf("IMG_1.jpg" to "%%%", "IMG_2.jpg" to b64(jpeg()), "IMG_2.jpg" to b64(jpeg())), offered)
        assertEquals(listOf("IMG_2.jpg"), kept.map { it.name })
    }

    @Test
    fun readingTheFieldNeverThrows() {
        assertTrue(OfferPreviews.read(ProtocolMessages.message("offer")).isEmpty())
        assertTrue(OfferPreviews.read(ProtocolMessages.message("offer") { put("previews", JsonNull) }).isEmpty())
        assertTrue(OfferPreviews.read(ProtocolMessages.message("offer") { put("previews", JsonPrimitive("x")) }).isEmpty())
        val odd = JsonArray(listOf(JsonPrimitive(3), JsonNull, OfferPreviews.write(listOf(OfferPreview("a.jpg", jpeg())))[0]))
        val read = OfferPreviews.read(ProtocolMessages.message("offer") { put("previews", odd) })
        assertEquals(listOf("a.jpg"), read.map { it.first })
    }

    @Test
    fun writtenPreviewsReadBackTheSame() {
        val picture = jpeg()
        val message = ProtocolMessages.message("offer") { put("previews", OfferPreviews.write(listOf(OfferPreview("IMG_1.jpg", picture)))) }
        val again = ProtocolMessages.parse(message.toString())
        val kept = OfferPreviews.accept(OfferPreviews.read(again), offered)
        assertArrayEquals(picture, kept.single().jpeg)
        assertTrue(message.toString().contains("\"jpeg\""))
    }

    @Test
    fun jpegSizeIsReadFromTheFrameHeader() {
        assertEquals(200 to 150, OfferPreviews.jpegSize(jpeg(200, 150)))
        assertNull(OfferPreviews.jpegSize(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
    }
}
