package app.hida.vault.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * A motion photo is a still image with an MP4 appended; the parser finds the MP4 by its "ftyp" box.
 * The bytes below are synthetic: a filler that never contains "ftyp", then a box of the kind an
 * MP4 starts with (4-byte size, "ftyp", brand), then more filler as the video's payload.
 */
class MotionPhotoParserTest {

    private val parser = MotionPhotoParser()

    private fun filler(size: Int, fill: Byte): ByteArray = ByteArray(size) { fill }

    /** size (big-endian) + "ftyp" + "isom" + zeros up to [boxSize] bytes. */
    private fun ftypBox(boxSize: Int): ByteArray {
        val box = ByteArray(boxSize)
        box[0] = (boxSize ushr 24).toByte()
        box[1] = (boxSize ushr 16).toByte()
        box[2] = (boxSize ushr 8).toByte()
        box[3] = boxSize.toByte()
        val tag = "ftypisom".toByteArray(Charsets.US_ASCII)
        tag.copyInto(box, 4, 0, minOf(tag.size, boxSize - 4))
        return box
    }

    private fun motionPhoto(imageSize: Int, videoPayload: Int, boxSize: Int = 24): Triple<ByteArray, ByteArray, ByteArray> {
        val image = filler(imageSize, 0x11)
        val video = ftypBox(boxSize) + filler(videoPayload, 0x22)
        return Triple(image + video, image, video)
    }

    @Test
    fun a_still_image_with_an_mp4_at_the_end_is_found_and_split_exactly() {
        val (bytes, image, video) = motionPhoto(imageSize = 12_000, videoPayload = 12_000)
        val info = parser.getMotionPhotoInfo(bytes)
        assertNotNull(info)
        assertEquals(12_000L, info!!.videoOffset)
        assertEquals(12_000L, info.imageLength)
        assertEquals(video.size.toLong(), info.videoLength)
        assertArrayEquals(video, parser.extractVideo(bytes, info))
        assertArrayEquals(image, parser.extractImage(bytes, info))
        // Nothing is lost or duplicated by the split.
        assertArrayEquals(bytes, parser.extractImage(bytes, info) + parser.extractVideo(bytes, info))
    }

    @Test
    fun a_file_with_no_video_is_not_a_motion_photo() {
        assertNull(parser.getMotionPhotoInfo(filler(50_000, 0x11)))
    }

    @Test
    fun a_file_too_small_to_hold_an_image_and_a_video_is_not_one() {
        val (bytes, _, _) = motionPhoto(imageSize = 5_000, videoPayload = 5_000)   // under 20 KiB in all
        assertNull(parser.getMotionPhotoInfo(bytes))
        assertNull(parser.getMotionPhotoInfo(ByteArray(0)))
    }

    @Test
    fun a_video_shorter_than_ten_kib_is_not_counted() {
        val (bytes, _, _) = motionPhoto(imageSize = 30_000, videoPayload = 5_000)
        assertNull(parser.getMotionPhotoInfo(bytes))
    }

    @Test
    fun a_video_of_exactly_ten_kib_is_counted() {
        val (bytes, _, video) = motionPhoto(imageSize = 30_000, videoPayload = 10 * 1024 - 24)
        assertEquals(10 * 1024, video.size)
        val info = parser.getMotionPhotoInfo(bytes)
        assertNotNull(info)
        assertEquals(30_000L, info!!.videoOffset)
    }

    @Test
    fun an_ftyp_with_an_impossible_box_size_is_skipped() {
        // Box sizes of an MP4 header are 8 to 64 bytes; anything else is just bytes that spell "ftyp".
        for (badSize in listOf(0, 7, 65, 1_000_000)) {
            val image = filler(12_000, 0x11)
            val fake = ftypBox(24).also {
                it[0] = (badSize ushr 24).toByte(); it[1] = (badSize ushr 16).toByte()
                it[2] = (badSize ushr 8).toByte(); it[3] = badSize.toByte()
            }
            val bytes = image + fake + filler(12_000, 0x22)
            assertNull("box size $badSize", parser.getMotionPhotoInfo(bytes))
        }
    }

    @Test
    fun the_box_size_limits_themselves_are_accepted() {
        for (goodSize in listOf(8, 64)) {
            val (bytes, _, _) = motionPhoto(imageSize = 12_000, videoPayload = 12_000, boxSize = goodSize)
            val info = parser.getMotionPhotoInfo(bytes)
            assertNotNull("box size $goodSize", info)
            assertEquals(12_000L, info!!.videoOffset)
        }
    }

    @Test
    fun a_false_ftyp_inside_the_image_is_passed_over_for_the_real_video() {
        val image = filler(8_000, 0x11)
        val fake = ftypBox(24).also { it[3] = 0 }                    // size 0: not a real box
        val real = ftypBox(24)
        val bytes = image + fake + filler(4_000, 0x11) + real + filler(12_000, 0x22)
        val info = parser.getMotionPhotoInfo(bytes)
        assertNotNull(info)
        assertEquals((8_000 + 24 + 4_000).toLong(), info!!.videoOffset)
    }

    @Test
    fun an_ftyp_in_the_first_kilobyte_of_the_image_is_never_taken_for_the_video() {
        val head = ftypBox(24) + filler(12_000, 0x11) + filler(12_000, 0x22)   // header at offset 0
        assertNull(parser.getMotionPhotoInfo(head))
        val atOffset100 = filler(100, 0x11) + ftypBox(24) + filler(30_000, 0x22)
        assertNull(parser.getMotionPhotoInfo(atOffset100))
    }

    @Test
    fun files_are_read_the_same_way_and_a_missing_file_is_simply_not_one() {
        val (bytes, _, _) = motionPhoto(imageSize = 12_000, videoPayload = 12_000)
        val file = File.createTempFile("motion", ".jpg")
        try {
            file.writeBytes(bytes)
            assertEquals(parser.getMotionPhotoInfo(bytes), parser.getMotionPhotoInfo(file))
            file.writeBytes(filler(50_000, 0x11))
            assertNull(parser.getMotionPhotoInfo(file))
            file.writeBytes(ByteArray(10))
            assertNull(parser.getMotionPhotoInfo(file))
        } finally {
            file.delete()
        }
        assertNull(parser.getMotionPhotoInfo(File(file.parentFile, "does-not-exist-${System.nanoTime()}.jpg")))
    }
}
