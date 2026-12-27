package app.hida.vault.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileTypesTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun text(s: String) = s.toByteArray(Charsets.ISO_8859_1)
    private fun ext(name: String?, mime: String?, head: ByteArray) = FileTypes.extensionFor(name, mime, head, head.size)

    private val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0x10) + text("JFIF")
    private val png = bytes(0x89) + text("PNG\r\n") + bytes(0x1A, 0x0A)
    private fun iso(brand: String) = bytes(0, 0, 0, 0x18) + text("ftyp$brand") + ByteArray(8)

    @Test
    fun content_wins_over_a_wrong_or_missing_name() {
        assertEquals("jpg", ext(null, null, jpeg))
        assertEquals("jpg", ext("bin", "application/octet-stream", jpeg))
        assertEquals("png", ext("jpg", "image/jpeg", png))
        assertEquals("pdf", ext("", null, text("%PDF-1.7\n")))
        assertEquals("flac", ext("mp3", null, text("fLaC") + ByteArray(8)))
    }

    @Test
    fun a_name_that_fits_the_content_is_kept() {
        assertEquals("jpeg", ext("JPEG", null, jpeg))
        assertEquals("m4a", ext("m4a", null, iso("isom")))
        assertEquals("mov", ext("mov", null, iso("qt  ")))
        assertEquals("docx", ext("docx", null, text("PK\u0003\u0004") + ByteArray(8)))
        assertEquals("dng", ext("dng", null, text("II*\u0000") + ByteArray(8)))
    }

    @Test
    fun containers_are_told_apart() {
        assertEquals("heic", ext(null, null, iso("heic")))
        assertEquals("avif", ext(null, null, iso("avif")))
        assertEquals("m4a", ext(null, null, iso("M4A ")))
        assertEquals("mp4", ext(null, null, iso("isom")))
        assertEquals("webp", ext(null, null, text("RIFF") + ByteArray(4) + text("WEBP")))
        assertEquals("wav", ext(null, null, text("RIFF") + ByteArray(4) + text("WAVE")))
        assertEquals("avi", ext(null, null, text("RIFF") + ByteArray(4) + text("AVI ")))
        assertEquals("webm", ext(null, null, bytes(0x1A, 0x45, 0xDF, 0xA3) + ByteArray(8) + text("webm")))
        assertEquals("mkv", ext(null, null, bytes(0x1A, 0x45, 0xDF, 0xA3) + ByteArray(8) + text("matroska")))
        assertEquals("opus", ext(null, null, text("OggS") + ByteArray(24) + text("OpusHead")))
        assertEquals("ogv", ext("ogg", null, text("OggS") + ByteArray(24) + bytes(0x80) + text("theora")))
        assertEquals("wma", ext("wma", null, bytes(0x30, 0x26, 0xB2, 0x75, 0x8E, 0x66)))
        assertEquals("wmv", ext(null, null, bytes(0x30, 0x26, 0xB2, 0x75, 0x8E, 0x66)))
    }

    @Test
    fun sound_without_a_container_is_recognised_and_utf16_text_is_not_sound() {
        assertEquals("mp3", ext(null, null, text("ID3") + ByteArray(16)))
        assertEquals("mp3", ext(null, null, bytes(0xFF, 0xFB, 0x90, 0x64)))
        assertEquals("aac", ext(null, null, bytes(0xFF, 0xF1, 0x50, 0x80)))
        assertNull(FileTypes.sniff(bytes(0xFF, 0xFE, 0x68, 0x00, 0x69, 0x00), 6))
    }

    @Test
    fun the_name_then_the_mime_type_decide_when_the_content_does_not() {
        val unknown = bytes(1, 2, 3, 4, 0, 0, 9, 9)
        assertEquals("xyz", ext("xyz", "video/mp4", unknown))
        assertEquals("mkv", ext("", "video/x-matroska", unknown))
        assertEquals("bin", ext(null, "application/octet-stream", unknown))
        assertEquals("txt", ext(null, null, text("hello\nworld\n")))
        assertEquals("abc", FileTypes.extensionFor(null, "application/x-abc", unknown, unknown.size) { "abc" })
    }

    @Test
    fun text_with_a_media_name_is_text_and_svg_is_a_picture() {
        assertEquals("txt", ext("ts", null, text("export const a = 1;\n")))
        assertEquals("svg", ext("svg", null, text("<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\"/>")))
        assertEquals("svg", ext(null, null, text("<svg viewBox=\"0 0 1 1\"></svg>")))
        assertEquals("xml", ext("xml", null, text("<?xml version=\"1.0\"?><note/>")))
    }

    @Test
    fun the_extension_is_always_a_safe_token() {
        assertEquals("ab12", FileTypes.cleanExtension("../A-b/1.2"))
        assertEquals(10, FileTypes.cleanExtension("abcdefghijklmnop").length)
        assertEquals("bin", ext("../..", null, bytes(1, 2, 3, 4, 0)))
    }

    @Test
    fun kinds_follow_the_extension_and_unknown_files_are_documents() {
        assertEquals(FileTypes.Kind.IMAGE, FileTypes.kindOf("HEIC"))
        assertEquals(FileTypes.Kind.VIDEO, FileTypes.kindOf("mkv"))
        assertEquals(FileTypes.Kind.AUDIO, FileTypes.kindOf("opus"))
        assertEquals(FileTypes.Kind.DOCUMENT, FileTypes.kindOf("pdf"))
        assertEquals(FileTypes.Kind.DOCUMENT, FileTypes.kindOf("bin"))
        assertEquals(FileTypes.Kind.DOCUMENT, FileTypes.kindOf(""))
    }
}
