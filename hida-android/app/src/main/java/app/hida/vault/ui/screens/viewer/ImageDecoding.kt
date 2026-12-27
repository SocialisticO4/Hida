package app.hida.vault.ui.screens.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * A picture ready to draw. [drawable] is a hardware bitmap, or an animation that plays by
 * itself (GIF, animated WebP, animated HEIF/AVIF). [fullWidth] x [fullHeight] is the size of
 * the file's picture; the bitmap may be a half or a quarter of it for very large photos.
 */
internal class DecodedImage(
    val drawable: Drawable,
    val fullWidth: Int,
    val fullHeight: Int,
    val mimeType: String?,
    val animated: Boolean,
) {
    val aspect: Float get() = drawable.intrinsicWidth.toFloat() / drawable.intrinsicHeight.coerceAtLeast(1)
    /** How many of the file's pixels one bitmap pixel stands for (1, 2, 4...). */
    val sample: Float get() = fullWidth.toFloat() / drawable.intrinsicWidth.coerceAtLeast(1)
}

/** Pixels a whole-picture bitmap may have: a 12-megapixel photo in full, larger ones halved. */
private const val MAX_BITMAP_PIXELS = 12_600_000L

/**
 * Decodes the picture behind a vault Uri with the platform's own decoder: JPEG, PNG, WebP, GIF,
 * HEIC/HEIF, AVIF, BMP, ICO, WBMP and camera RAW (DNG and others) as far as the phone supports
 * them, turned the right way up, wide-colour and animated ones included. SVG goes through
 * [decodeSvg]. Nothing is written anywhere; the bytes come from the vault provider.
 */
internal suspend fun decodeImage(context: Context, uri: Uri, extension: String): DecodedImage? = withContext(Dispatchers.IO) {
    runCatching {
        if (extension.equals("svg", ignoreCase = true)) return@runCatching decodeSvg(context, uri)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            var width = 0
            var height = 0
            var mime: String? = null
            var animated = false
            val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                width = info.size.width
                height = info.size.height
                mime = info.mimeType
                animated = info.isAnimated
                if (!animated) {
                    var sample = 1
                    while ((width.toLong() / sample) * (height.toLong() / sample) > MAX_BITMAP_PIXELS) sample *= 2
                    if (sample > 1) decoder.setTargetSampleSize(sample)
                }
            }
            DecodedImage(drawable, width, height, mime, animated)
        } else {
            decodeLegacy(context, uri)
        }
    }.getOrNull()
}

/** Android 8.x has no ImageDecoder: a still bitmap, rotated by its EXIF tag. */
private fun decodeLegacy(context: Context, uri: Uri): DecodedImage? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while ((bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > MAX_BITMAP_PIXELS) sample *= 2
    val bitmap = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return null
    val turn = exifRotation(context, uri)
    val upright = if (turn == 0) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
    val swapped = turn == 90 || turn == 270
    return DecodedImage(
        BitmapDrawable(context.resources, upright),
        if (swapped) bounds.outHeight else bounds.outWidth,
        if (swapped) bounds.outWidth else bounds.outHeight,
        bounds.outMimeType, animated = false,
    )
}

/** Degrees the stored picture must be turned clockwise to stand upright; -1 when it is mirrored. */
internal fun exifRotation(context: Context, uri: Uri): Int = runCatching {
    context.contentResolver.openInputStream(uri)?.use { stream ->
        when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_NORMAL, ExifInterface.ORIENTATION_UNDEFINED -> 0
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> -1
        }
    } ?: 0
}.getOrDefault(0)

/** Draws a drawable to fill its box, and keeps an animated one running while it is on screen. */
@Composable
internal fun DrawableImage(drawable: Drawable, modifier: Modifier = Modifier) {
    var frame by remember(drawable) { mutableIntStateOf(0) }
    DisposableEffect(drawable) {
        val handler = Handler(Looper.getMainLooper())
        drawable.callback = object : Drawable.Callback {
            override fun invalidateDrawable(who: Drawable) {
                frame++
            }

            override fun scheduleDrawable(who: Drawable, what: Runnable, time: Long) {
                handler.postAtTime(what, time)
            }

            override fun unscheduleDrawable(who: Drawable, what: Runnable) {
                handler.removeCallbacks(what)
            }
        }
        (drawable as? Animatable)?.start()
        onDispose {
            (drawable as? Animatable)?.stop()
            drawable.callback = null
            handler.removeCallbacksAndMessages(null)
        }
    }
    Canvas(modifier) {
        frame // read, so each new frame of an animation redraws
        drawable.setBounds(0, 0, size.width.roundToInt(), size.height.roundToInt())
        drawIntoCanvas { drawable.draw(it.nativeCanvas) }
    }
}

/**
 * Decodes one part of a large photo at full sharpness, for deep zoom. Works for JPEG, PNG and
 * WebP that are stored upright or turned by a quarter or half turn.
 */
internal class RegionSource private constructor(
    private val pfd: ParcelFileDescriptor,
    private val decoder: BitmapRegionDecoder,
    private val turn: Int,
) : Closeable {

    /**
     * The part [left]..[right] x [top]..[bottom] of the upright picture (fractions of its width
     * and height), scaled down no further than needed to be [targetWidth] pixels wide.
     */
    @Synchronized
    fun decode(left: Float, top: Float, right: Float, bottom: Float, targetWidth: Int): Bitmap? {
        if (decoder.isRecycled) return null
        val w = decoder.width
        val h = decoder.height
        // The same part in the stored (unturned) picture.
        val box = when (turn) {
            90 -> floatArrayOf(top, 1 - right, bottom, 1 - left)
            180 -> floatArrayOf(1 - right, 1 - bottom, 1 - left, 1 - top)
            270 -> floatArrayOf(1 - bottom, left, 1 - top, right)
            else -> floatArrayOf(left, top, right, bottom)
        }
        val rect = Rect(
            (box[0] * w).toInt().coerceIn(0, w - 1), (box[1] * h).toInt().coerceIn(0, h - 1),
            (box[2] * w).roundToInt().coerceIn(1, w), (box[3] * h).roundToInt().coerceIn(1, h),
        )
        if (rect.width() <= 0 || rect.height() <= 0) return null
        val shownWidth = if (turn == 90 || turn == 270) rect.height() else rect.width()
        var sample = 1
        while (shownWidth / (sample * 2) >= targetWidth) sample *= 2
        val part = decoder.decodeRegion(rect, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        if (turn == 0) return part
        return Bitmap.createBitmap(part, 0, 0, part.width, part.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
            .also { if (it !== part) part.recycle() }
    }

    @Synchronized
    override fun close() {
        runCatching { decoder.recycle() }
        runCatching { pfd.close() }
    }

    companion object {
        private val SUPPORTED = setOf("image/jpeg", "image/png", "image/webp")

        suspend fun open(context: Context, uri: Uri, mimeType: String?): RegionSource? = withContext(Dispatchers.IO) {
            if (mimeType !in SUPPORTED) return@withContext null
            runCatching {
                val turn = exifRotation(context, uri)
                if (turn < 0) return@runCatching null
                val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: return@runCatching null
                val decoder = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) BitmapRegionDecoder.newInstance(pfd)
                    else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(pfd.fileDescriptor, false)
                } catch (e: Exception) {
                    pfd.close()
                    throw e
                }
                if (decoder == null) {
                    pfd.close()
                    null
                } else RegionSource(pfd, decoder, turn)
            }.getOrNull()
        }
    }
}

/** What the photo itself says about how it was taken. Location is deliberately left out. */
internal suspend fun readPhotoFacts(context: Context, uri: Uri): List<Pair<String, String?>> = withContext(Dispatchers.IO) {
    runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            val taken = (exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME))?.let { raw ->
                runCatching {
                    SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(raw)?.let {
                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(it)
                    }
                }.getOrNull()
            }
            val camera = listOfNotNull(exif.getAttribute(ExifInterface.TAG_MAKE)?.trim(), exif.getAttribute(ExifInterface.TAG_MODEL)?.trim())
                .filter { it.isNotEmpty() }
                .let { parts -> if (parts.size == 2 && parts[1].startsWith(parts[0], ignoreCase = true)) listOf(parts[1]) else parts }
                .joinToString(" ")
            val aperture = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let { "f/${trimNumber(it)}" }
            val shutter = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let {
                if (it >= 1) "${trimNumber(it)} s" else "1/${(1 / it).roundToInt()} s"
            }
            val iso = exif.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0).takeIf { it > 0 }?.let { "ISO $it" }
            val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { "${trimNumber(it)} mm" }
            listOf(
                "Taken" to taken,
                "Camera" to camera.takeIf { it.isNotEmpty() },
                "Settings" to listOfNotNull(aperture, shutter, iso, focal).joinToString(" · ").takeIf { it.isNotEmpty() },
                "Location" to if (exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE) != null) "Stored inside the photo" else null,
            )
        }
    }.getOrNull().orEmpty()
}

private fun trimNumber(value: Double): String =
    String.format(Locale.US, "%.1f", value).removeSuffix(".0")
