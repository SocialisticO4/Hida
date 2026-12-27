package app.hida.vault.core

/**
 * What kind of file something is. The kind is carried by the extension of the file's random
 * name inside the vault, and that extension is chosen at import by [extensionFor]: from the
 * file's first bytes where they are telling, then from its name, then from the MIME type the
 * picker reported. A file therefore lands in the right section even when its name lies or has
 * no extension at all. Entries imported by older versions keep the extension they were given.
 */
internal object FileTypes {

    enum class Kind { IMAGE, VIDEO, AUDIO, DOCUMENT }

    /** Pictures the platform decoders (and the SVG library) can draw. */
    val IMAGE: Set<String> = setOf(
        "jpg", "jpeg", "jpe", "jfif", "png", "gif", "webp", "heic", "heif", "avif", "bmp", "wbmp", "ico", "svg",
        // Camera RAW, decoded by the platform where it knows the camera.
        "dng", "cr2", "nef", "nrw", "arw", "rw2", "orf", "pef", "srw", "raf",
    )

    /** Video containers. Not all can be played (WMV, RealMedia need decoders Android lacks). */
    val VIDEO: Set<String> = setOf(
        "mp4", "m4v", "mov", "3gp", "3gpp", "3g2", "webm", "mkv", "avi", "mpeg", "mpg", "mpe", "m2v", "vob",
        "ts", "mts", "m2ts", "flv", "f4v", "ogv", "wmv", "asf", "divx", "rm", "rmvb",
    )

    val AUDIO: Set<String> = setOf(
        "mp3", "m4a", "m4b", "aac", "wav", "wave", "ogg", "oga", "opus", "flac", "amr", "awb", "mka", "mid", "midi",
        "wma", "ac3", "eac3", "ec3", "ac4", "mp2", "mpga", "aif", "aiff", "ape", "wv", "dts", "ra", "3ga",
    )

    /** Everything that is not a picture, a video or sound is a document: any file is welcome. */
    fun kindOf(extension: String): Kind = when (extension.lowercase()) {
        in IMAGE -> Kind.IMAGE
        in VIDEO -> Kind.VIDEO
        in AUDIO -> Kind.AUDIO
        else -> Kind.DOCUMENT
    }

    /** A signature that was recognised: its usual extension, and the others that are just as right. */
    class Sniffed(val extension: String, val alsoFine: Set<String> = emptySet())

    private fun ByteArray.at(i: Int): Int = this[i].toInt() and 0xFF

    private fun ByteArray.has(offset: Int, text: String, length: Int): Boolean {
        if (offset + text.length > length) return false
        for (i in text.indices) if (this[offset + i] != text[i].code.toByte()) return false
        return true
    }

    private fun ByteArray.find(text: String, length: Int, from: Int = 0, until: Int = length): Int {
        val end = minOf(until, length) - text.length
        var i = from
        while (i <= end) {
            if (has(i, text, length)) return i
            i++
        }
        return -1
    }

    /** Recognises a file from its first [length] bytes (a few kilobytes are plenty), or null. */
    fun sniff(head: ByteArray, length: Int): Sniffed? {
        val n = minOf(length, head.size)
        if (n < 4) return null
        return when {
            head.at(0) == 0xFF && head.at(1) == 0xD8 && head.at(2) == 0xFF -> Sniffed("jpg", setOf("jpeg", "jpe", "jfif"))
            n >= 8 && head.at(0) == 0x89 && head.has(1, "PNG\r\n", n) -> Sniffed("png")
            head.has(0, "GIF87a", n) || head.has(0, "GIF89a", n) -> Sniffed("gif")
            head.has(0, "%PDF-", n) -> Sniffed("pdf")
            head.has(0, "RIFF", n) && n >= 12 -> when {
                head.has(8, "WEBP", n) -> Sniffed("webp")
                head.has(8, "WAVE", n) -> Sniffed("wav", setOf("wave"))
                head.has(8, "AVI ", n) -> Sniffed("avi", setOf("divx"))
                else -> null
            }
            n >= 12 && head.has(4, "ftyp", n) -> isoBrand(String(head, 8, 4, Charsets.ISO_8859_1))
            head.at(0) == 0x1A && head.at(1) == 0x45 && head.at(2) == 0xDF && head.at(3) == 0xA3 ->
                if (head.find("webm", n, until = 64) >= 0) Sniffed("webm", setOf("mka", "weba")) else Sniffed("mkv", setOf("mka", "mk3d", "webm"))
            head.has(0, "OggS", n) -> when {
                head.find("theora", n, until = 512) >= 0 || head.find("\u0001video", n, until = 512) >= 0 -> Sniffed("ogv", setOf("ogm"))
                head.find("OpusHead", n, until = 512) >= 0 -> Sniffed("opus", setOf("ogg", "oga"))
                else -> Sniffed("ogg", setOf("oga", "opus", "spx"))
            }
            head.has(0, "fLaC", n) -> Sniffed("flac")
            head.has(0, "ID3", n) -> Sniffed("mp3", setOf("mp2", "mpga", "aac", "flac", "wav", "aif", "aiff"))
            head.has(0, "#!AMR-WB", n) -> Sniffed("awb", setOf("amr"))
            head.has(0, "#!AMR", n) -> Sniffed("amr")
            head.has(0, "MThd", n) -> Sniffed("mid", setOf("midi"))
            head.has(0, "FORM", n) && n >= 12 && (head.has(8, "AIFF", n) || head.has(8, "AIFC", n)) -> Sniffed("aiff", setOf("aif"))
            head.has(0, "FLV", n) && head.at(3) == 0x01 -> Sniffed("flv", setOf("f4v"))
            // ASF, the container of WMV and WMA: which of the two the name has to say.
            head.at(0) == 0x30 && head.at(1) == 0x26 && head.at(2) == 0xB2 && head.at(3) == 0x75 -> Sniffed("wmv", setOf("wma", "asf"))
            head.has(0, ".RMF", n) -> Sniffed("rm", setOf("rmvb", "ra"))
            head.at(0) == 0x00 && head.at(1) == 0x00 && head.at(2) == 0x01 && head.at(3) == 0xBA -> Sniffed("mpg", setOf("mpeg", "mpe", "vob", "m2v"))
            head.at(0) == 0x47 && n > 376 && head.at(188) == 0x47 && head.at(376) == 0x47 -> Sniffed("ts", setOf("mts", "m2ts"))
            n > 388 && head.at(4) == 0x47 && head.at(196) == 0x47 && head.at(388) == 0x47 -> Sniffed("m2ts", setOf("mts", "ts"))
            head.has(0, "BM", n) && n >= 14 && head.at(6) == 0 && head.at(7) == 0 && head.at(8) == 0 && head.at(9) == 0 -> Sniffed("bmp")
            // TIFF: camera RAW files are TIFFs too, so a RAW name is kept.
            (head.has(0, "II*\u0000", n) || head.has(0, "MM\u0000*", n)) ->
                Sniffed("tif", setOf("tiff", "dng", "cr2", "nef", "nrw", "arw", "rw2", "orf", "pef", "srw"))
            // ZIP: also Office files, EPUB, APK and many more; the name knows which.
            head.has(0, "PK\u0003\u0004", n) -> Sniffed(
                "zip",
                setOf("docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "apk", "jar", "kmz", "cbz", "xpi", "aab", "apks", "xapk", "3mf"),
            )
            head.at(0) == 0xFF && (head.at(1) and 0xF6) == 0xF0 -> Sniffed("aac")
            // An MPEG audio frame header. 0xFFFE and 0xFFFF are left out: that is how UTF-16 text starts.
            head.at(0) == 0xFF && head.at(1) < 0xFE && (head.at(1) and 0xE0) == 0xE0 && (head.at(1) and 0x06) != 0 &&
                (head.at(2) and 0xF0) != 0xF0 && (head.at(2) and 0xF0) != 0 && (head.at(2) and 0x0C) != 0x0C ->
                Sniffed("mp3", setOf("mp2", "mpga"))
            looksLikeSvg(head, n) -> Sniffed("svg")
            else -> null
        }
    }

    private fun isoBrand(brand: String): Sniffed = when {
        brand == "heic" || brand == "heix" || brand == "hevc" || brand == "hevx" || brand == "heim" || brand == "heis" -> Sniffed("heic", setOf("heif"))
        brand == "mif1" || brand == "msf1" -> Sniffed("heif", setOf("heic", "avif"))
        brand == "avif" || brand == "avis" -> Sniffed("avif")
        brand.startsWith("M4A") || brand.startsWith("M4B") || brand.startsWith("M4P") -> Sniffed("m4a", setOf("m4b", "mp4", "aac"))
        brand.startsWith("qt") -> Sniffed("mov", setOf("mp4", "m4v", "qt"))
        brand.startsWith("3g2") -> Sniffed("3g2", setOf("3gp", "3gpp", "mp4"))
        brand.startsWith("3g") -> Sniffed("3gp", setOf("3gpp", "3g2", "3ga", "mp4", "m4a"))
        brand == "crx " -> Sniffed("cr3")
        // Plain MP4: sound-only MP4s carry these brands as well, so an audio name is kept.
        else -> Sniffed("mp4", setOf("m4v", "mov", "m4a", "m4b", "f4v", "3gp", "3gpp"))
    }

    private fun looksLikeSvg(head: ByteArray, n: Int): Boolean {
        var i = 0
        if (n >= 3 && head.at(0) == 0xEF && head.at(1) == 0xBB && head.at(2) == 0xBF) i = 3
        while (i < n && (head[i] == ' '.code.toByte() || head[i] == '\n'.code.toByte() || head[i] == '\r'.code.toByte() || head[i] == '\t'.code.toByte())) i++
        if (!(head.has(i, "<?xml", n) || head.has(i, "<svg", n) || head.has(i, "<!DOCTYPE svg", n) || head.has(i, "<!--", n))) return false
        return head.find("<svg", n) >= 0
    }

    /** True when the bytes read as plain text: no NUL and no control characters but white space. */
    fun looksLikeText(head: ByteArray, length: Int): Boolean {
        val n = minOf(length, head.size)
        if (n == 0) return false
        for (i in 0 until n) {
            val b = head.at(i)
            if (b == 0 || (b < 0x20 && b != 0x09 && b != 0x0A && b != 0x0D && b != 0x0C && b != 0x1B)) return false
        }
        return true
    }

    private val MIME_TO_EXTENSION = mapOf(
        "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp", "image/heic" to "heic",
        "image/heif" to "heif", "image/avif" to "avif", "image/bmp" to "bmp", "image/x-ms-bmp" to "bmp", "image/svg+xml" to "svg",
        "image/x-adobe-dng" to "dng", "image/vnd.wap.wbmp" to "wbmp", "image/x-icon" to "ico",
        "video/mp4" to "mp4", "video/quicktime" to "mov", "video/3gpp" to "3gp", "video/3gpp2" to "3g2", "video/webm" to "webm",
        "video/x-matroska" to "mkv", "video/avi" to "avi", "video/x-msvideo" to "avi", "video/mpeg" to "mpg", "video/mp2t" to "ts",
        "video/mp2ts" to "ts", "video/x-flv" to "flv", "video/ogg" to "ogv", "video/x-ms-wmv" to "wmv", "video/x-ms-asf" to "asf",
        "audio/mpeg" to "mp3", "audio/mp4" to "m4a", "audio/aac" to "aac", "audio/aac-adts" to "aac", "audio/wav" to "wav",
        "audio/x-wav" to "wav", "audio/ogg" to "ogg", "application/ogg" to "ogg", "audio/opus" to "opus", "audio/flac" to "flac",
        "audio/x-flac" to "flac", "audio/amr" to "amr", "audio/amr-wb" to "awb", "audio/3gpp" to "3ga", "audio/x-matroska" to "mka",
        "audio/webm" to "mka", "audio/midi" to "mid", "audio/x-ms-wma" to "wma", "audio/ac3" to "ac3", "audio/eac3" to "eac3",
        "application/pdf" to "pdf", "text/plain" to "txt", "text/csv" to "csv", "text/html" to "html", "text/markdown" to "md",
        "application/json" to "json", "application/xml" to "xml", "text/xml" to "xml", "application/zip" to "zip",
    )

    private val EXTENSION_TO_MIME: Map<String, String> = HashMap<String, String>().apply {
        // The first MIME type listed for an extension above is the one to tell other apps.
        for ((mime, ext) in MIME_TO_EXTENSION) putIfAbsent(ext, mime)
        put("jpeg", "image/jpeg")
        put("m4v", "video/mp4")
        put("mts", "video/mp2t")
        put("m2ts", "video/mp2t")
        put("mpeg", "video/mpeg")
        put("oga", "audio/ogg")
        put("m4b", "audio/mp4")
        put("tif", "image/tiff")
        put("tiff", "image/tiff")
        put("heif", "image/heif")
    }

    /** The MIME type to hand another app or the phone's media library, or null if unknown here. */
    fun mimeFor(extension: String): String? = EXTENSION_TO_MIME[extension.lowercase()]

    /** A short, lowercase, letters-and-digits token: safe as part of a file name. */
    fun cleanExtension(raw: String?): String =
        raw.orEmpty().lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(10)

    /**
     * The extension to store a new file under. [nameExtension] is what its name ends in (may be
     * empty), [mime] what the picker said, [head] its first [length] bytes; [platformExtension]
     * maps a MIME type to an extension the way the phone does (for types not listed here).
     */
    fun extensionFor(
        nameExtension: String?,
        mime: String?,
        head: ByteArray,
        length: Int,
        platformExtension: (String) -> String? = { null },
    ): String {
        val named = cleanExtension(nameExtension)
        val sniffed = sniff(head, length)
        if (sniffed != null) {
            return if (named.isNotEmpty() && (named == sniffed.extension || named in sniffed.alsoFine)) named else sniffed.extension
        }
        // A media name over plain text is not media (a ".ts" TypeScript file is not a video).
        if (named.isNotEmpty() && kindOf(named) != Kind.DOCUMENT && named != "svg" && looksLikeText(head, length)) return "txt"
        if (named.isNotEmpty()) return named
        val known = mime?.lowercase()?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() && it != "application/octet-stream" }
        val fromMime = known?.let { MIME_TO_EXTENSION[it] ?: cleanExtension(platformExtension(it)) }?.takeIf { it.isNotEmpty() }
        if (fromMime != null) return fromMime
        return if (looksLikeText(head, length)) "txt" else "bin"
    }
}
