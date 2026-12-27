package app.hida.vault.core

import android.media.ExifInterface
import android.os.Build
import androidx.annotation.RequiresApi
import java.io.IOException
import java.util.UUID

/**
 * The place a photo or video was taken is blank in what Android handed over, which it does for apps
 * without ACCESS_MEDIA_LOCATION: from Android 17 also for a file picked in the system's file picker.
 * It isn't known that the file itself is like that, so nothing was added to the vault: moving that
 * copy in could lose the place for good.
 */
class LocationHiddenException(
    /** Picked under Downloads, where no permission of Hida's settles it. Picked elsewhere, it does. */
    val fromDownloads: Boolean,
) : IOException("This file's location is blank")

/**
 * Tells a blanked place from one that was never there. Android writes zeros over the values and
 * leaves the size and the structure around them (MediaProvider's RedactionUtils and IsoInterface),
 * so an EXIF latitude of zeros that is neither north nor south, or a box in an MP4 without a type,
 * gives it away.
 */
internal object HiddenLocation {
    private const val MAX_XMP_BYTES = 1L * 1024 * 1024
    private const val MAX_BOXES = 100_000

    private const val FTYP = 0x66747970
    private const val HDLR = 0x68646c72
    private const val META = 0x6d657461
    private const val UUID_BOX = 0x75756964
    private const val XMP_BOX = 0x584d505f
    private val XMP_UUID = UUID.fromString("be7acfcb-97a9-42e8-9c71-999491e3afac")

    /** moov, trak, mdia, minf, udta, ilst and meta: every box a place can be inside of. */
    private val PARENTS = setOf(0x6d6f6f76, 0x7472616b, 0x6d646961, 0x6d696e66, 0x75647461, 0x696c7374, META)

    fun isIn(file: VaultFileReader): Boolean =
        // Android 10 is the first to hide it.
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && (inBoxes(file) || inExif(file))

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun inExif(file: VaultFileReader): Boolean {
        // Not closed: that would close the reader, which the caller owns.
        val exif = try {
            ExifInterface(ChunkedDecryptionInputStream(file))
        } catch (_: Exception) {
            return false
        }
        // 0/0 is read as 0/1, the same as for a real place on the equator; that one says N or S as well.
        val latitude = exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE)
        if (!latitude.isNullOrEmpty() && latitude.split(',').all { it.startsWith("0/") } &&
            exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE_REF)?.any(Char::isLetter) != true
        ) return true
        return exif.getAttributeBytes(ExifInterface.TAG_XMP)?.let(::hasHole) ?: false
    }

    private fun inBoxes(file: VaultFileReader): Boolean {
        val head = file.bytes(0, 8) ?: return false
        return head.int(4) == FTYP && Boxes(file).blanked(0, file.size, 0)
    }

    private class Boxes(private val file: VaultFileReader) {
        private var seen = 0

        /** Whether one of the boxes from [start] to [end], or inside them, was blanked. */
        fun blanked(start: Long, end: Long, depth: Int): Boolean {
            var at = start
            while (end - at >= 8 && seen++ < MAX_BOXES) {
                val head = file.bytes(at, 8) ?: return false
                var headSize = 8
                val type = head.int(4)
                val size = when (val short = head.int(0).toLong() and 0xFFFFFFFFL) {
                    0L -> end - at
                    1L -> {
                        headSize = 16
                        file.bytes(at + 8, 8)?.let { (it.int(0).toLong() shl 32) or (it.int(4).toLong() and 0xFFFFFFFFL) } ?: return false
                    }
                    else -> short
                }
                if (size < headSize || size > end - at) return false
                val body = at + headSize
                val boxEnd = at + size
                when {
                    // The first four bytes of an iTunes-style one are left standing.
                    type == 0 && head.int(0) != 0 && size > headSize + 4 -> if (isZero(body + 4, boxEnd)) return true
                    type == XMP_BOX -> if (hasHole(body, boxEnd)) return true
                    type == UUID_BOX -> {
                        val id = file.bytes(body, 16) ?: return false
                        val isXmp = id.long(0) == XMP_UUID.mostSignificantBits && id.long(8) == XMP_UUID.leastSignificantBits
                        if (isXmp && hasHole(body + 16, boxEnd)) return true
                    }
                    type in PARENTS && depth < 16 -> {
                        // In MP4 a meta box has four bytes before its children, in QuickTime it has none.
                        val skip = if (type == META && file.bytes(body, 8)?.int(4) != HDLR) 4 else 0
                        if (blanked(body + skip, boxEnd, depth + 1)) return true
                    }
                }
                at = boxEnd
            }
            return false
        }

        private fun isZero(from: Long, to: Long): Boolean =
            to - from <= MAX_XMP_BYTES && file.bytes(from, (to - from).toInt())?.all { it == 0.toByte() } == true

        private fun hasHole(from: Long, to: Long): Boolean =
            to - from <= MAX_XMP_BYTES && file.bytes(from, (to - from).toInt())?.let(::hasHole) == true
    }

    /** XMP is text, so zeros in the middle of it are not the author's. */
    private fun hasHole(xmp: ByteArray): Boolean {
        val end = xmp.indexOfLast { it != 0.toByte() }
        return (0 until end).any { xmp[it] == 0.toByte() }
    }

    private fun VaultFileReader.bytes(from: Long, count: Int): ByteArray? {
        if (count < 0 || from + count > size) return null
        val out = ByteArray(count)
        var done = 0
        while (done < count) {
            val n = read(from + done, out, done, count - done)
            if (n <= 0) return null
            done += n
        }
        return out
    }

    private fun ByteArray.int(at: Int): Int =
        (this[at].toInt() and 0xFF shl 24) or (this[at + 1].toInt() and 0xFF shl 16) or
            (this[at + 2].toInt() and 0xFF shl 8) or (this[at + 3].toInt() and 0xFF)

    private fun ByteArray.long(at: Int): Long = (int(at).toLong() shl 32) or (int(at + 4).toLong() and 0xFFFFFFFFL)
}
