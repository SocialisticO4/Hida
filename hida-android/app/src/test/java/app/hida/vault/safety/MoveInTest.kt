package app.hida.vault.safety

import android.app.Application
import android.net.Uri
import android.provider.MediaStore
import app.hida.vault.core.MovedIn
import app.hida.vault.ui.nav.AppState
import app.hida.vault.ui.screens.gallery.GalleryTab
import app.hida.vault.ui.screens.gallery.importInto
import app.hida.vault.ui.screens.gallery.moveInMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * Moving into the vault deletes the original, so the rule of [MoveOutSafetyTest] holds here too:
 * at every moment the whole file is outside, or whole and readable in the vault. And a move is no
 * copy: once done the file is in one place, once, and going back it returns where and as it was.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoveInTest {
    private lateinit var h: VaultHarness
    private lateinit var source: FakeSource
    private lateinit var outside: FakeOutside

    private val content = Samples.jpeg(300_000)
    private val camera = "primary:DCIM/Camera/IMG_1.jpg"

    @Before
    fun setUp() {
        h = VaultHarness()
        source = FakeSource.install()
        outside = FakeOutside.install()
        h.setUp()
    }

    private fun moveIn(uri: Uri): MovedIn = runBlocking { h.vault.moveIn(uri).getOrThrow() }

    private fun moveOut(path: String): Boolean = runBlocking { h.vault.exportMedia(path) }

    private fun folderOf(row: FakeOutside.Row) = row.values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH)

    // ───────── One place, not two ─────────

    @Test
    fun a_file_moved_in_is_whole_in_the_vault_and_gone_outside() {
        val big = Samples.mp4(700_000)
        for ((id, bytes) in listOf(camera to content, "primary:Movies/trip.mp4" to big, "primary:Documents/a.txt" to Samples.text(10), "primary:Download/empty.txt" to ByteArray(0))) {
            val (uri, item) = source.addOnPhone(id, bytes)
            val moved = moveIn(uri)
            assertTrue(id, moved.originalRemoved)
            assertTrue(id, item.gone)
            assertFalse(id, moved.alreadyThere)
            assertBytes(id, bytes, h.plaintext(moved.file.path))
            assertEquals(id, item.name, moved.file.originalName)
        }
        assertEquals(4, h.list().size)
    }

    @Test
    fun the_original_goes_only_when_the_vault_has_the_whole_file_and_its_name() {
        val (uri, item) = source.addOnPhone(camera, content)
        var checked = false
        item.onDelete = {
            val entry = h.list().single()
            assertEquals("IMG_1.jpg", entry.originalName)
            assertBytes("in the vault", content, h.plaintext(entry.path))
            checked = true
        }
        assertTrue(moveIn(uri).originalRemoved)
        assertTrue(checked)
    }

    @Test
    fun an_import_that_fails_does_not_touch_the_original() {
        val (broken, item) = source.addOnPhone(camera, content)
        item.failAfter = 299_999
        assertTrue(runBlocking { h.vault.moveIn(broken) }.isFailure)
        assertFalse(item.gone)

        val (locked, item2) = source.addOnPhone("primary:Movies/b.mp4", Samples.mp4(600_000))
        item2.at = 300_000
        item2.onAt = { h.vault.lock() }
        assertTrue(runBlocking { h.vault.moveIn(locked) }.isFailure)
        assertFalse(item2.gone)
        assertEquals(emptySet<String>(), h.filesOnDisk())
    }

    @Test
    fun an_original_that_must_not_or_can_not_go_stays_and_is_reported() {
        val cases = listOf<Pair<String, FakeSource.Item.() -> Unit>>(
            "the provider allows no delete" to { canDelete = false },
            "the provider refuses" to { deleteThrows = true },
            "the provider says yes and keeps it" to { deleteDoesNothing = true },
            "it was changed during the copy" to { at = 1_000; onAt = { modified = 1_600_000_000_000L } },
            "less was read than there is" to { claimedSize = 400_000 },
        )
        for ((i, case) in cases.withIndex()) {
            val (uri, item) = source.addOnPhone("primary:DCIM/$i.jpg", Samples.jpeg(200_000))
            case.second(item)
            val moved = moveIn(uri)
            assertFalse(case.first, moved.originalRemoved)
            assertFalse(case.first, item.gone)
            assertBytes(case.first, item.bytes, h.plaintext(moved.file.path))
        }
        for (uri in listOf(source.addOnPhone("77", Samples.jpeg(9_000), "cloud.jpg", FakeSource.CLOUD), source.add("app.jpg", Samples.jpeg(9_001)))) {
            assertFalse("a file that is not on the phone", moveIn(uri.first).originalRemoved)
            assertFalse(uri.second.gone)
        }
    }

    @Test
    fun a_full_phone_at_any_step_keeps_the_original_and_leaves_no_half_file() {
        // The write that fails is that of the file's name, of where it was, and of the file itself.
        for ((i, step) in listOf<(String) -> String>({ "$it.name" }, { ".from-$it" }, { it }).withIndex()) {
            val (uri, item) = source.addOnPhone("primary:DCIM/$i.mp4", Samples.mp4(600_000))
            var inTheWay: File? = null
            item.whileRead = {
                val part = h.mediaDir.list()!!.firstOrNull { it.startsWith(".tmp-") }
                if (part != null && inTheWay == null) inTheWay = File(h.mediaDir, step(part.removePrefix(".tmp-"))).also { File(it, "full").mkdirs() }
            }
            val result = runBlocking { h.vault.moveIn(uri) }
            assertTrue("step $i was reached", inTheWay != null)
            assertTrue("step $i", result.isFailure)
            assertFalse("step $i", item.gone)
            inTheWay!!.deleteRecursively()
            assertEquals("step $i", emptySet<String>(), h.filesOnDisk())
        }
    }

    @Test
    fun a_kill_at_any_moment_of_the_move_leaves_a_whole_file() {
        class Kill : Error()
        val big = Samples.mp4(900_000)
        for (moment in listOf(0L, 500_000L, 899_999L, -1L)) {
            val (uri, item) = source.addOnPhone("primary:Movies/$moment.mp4", big)
            if (moment >= 0) {
                item.at = moment
                item.onAt = { throw Kill() }
            } else {
                item.onDelete = { throw Kill() }
            }
            assertTrue(runCatching { moveIn(uri) }.exceptionOrNull() is Kill)
            assertFalse(item.gone)
            h.newProcess()
            h.unlock()
            for (entry in h.list()) assertBytes("no half file in the vault", big, h.plaintext(entry.path))
            assertEquals(if (moment >= 0) 0 else 1, h.list().size)
        }
    }

    @Test
    fun a_photo_too_large_for_memory_is_moved_whole() {
        val big = Samples.jpeg(66 * 1024 * 1024)
        val (uri, item) = source.addOnPhone(camera, big)
        val moved = moveIn(uri)
        assertTrue(item.gone)
        assertBytes("the photo", big, h.plaintext(moved.file.path))
    }

    // ───────── The same file twice ─────────

    @Test
    fun the_same_file_again_makes_no_second_copy_and_its_original_goes() {
        val first = moveIn(source.addOnPhone(camera, content).first)
        val folder = runBlocking { h.vault.createFolder("Trip", "gallery").also { h.vault.moveToFolder(listOf(first.file.path), it.id) } }
        val before = h.filesOnDisk()
        val (uri, item) = source.addOnPhone("primary:Pictures/copy of it.jpg", content.copyOf())
        val again = moveIn(uri)
        assertTrue(again.alreadyThere)
        assertTrue(again.originalRemoved)
        assertTrue(item.gone)
        assertEquals(first.file.path, again.file.path)
        assertEquals("it stays in its folder", folder.id, again.file.folderId)
        assertEquals("IMG_1.jpg", again.file.originalName)
        assertEquals("nothing new on storage", before, h.filesOnDisk())
    }

    @Test
    fun files_that_only_look_alike_are_all_kept() {
        val other = content.copyOf().also { it[299_000] = (it[299_000].toInt() xor 1).toByte() }
        moveIn(source.addOnPhone(camera, content).first)
        assertFalse(moveIn(source.addOnPhone("primary:Pictures/IMG_1.jpg", other).first).alreadyThere)
        moveIn(source.addOnPhone("primary:Documents/a.txt", ByteArray(0)).first)
        assertFalse(moveIn(source.addOnPhone("primary:Documents/b.txt", ByteArray(0)).first).alreadyThere)
        assertEquals(4, h.list().size)
    }

    @Test
    fun a_damaged_entry_does_not_stand_in_for_the_file() {
        val old = File(moveIn(source.addOnPhone(camera, content).first).file.path)
        old.writeBytes(old.readBytes().also { it[290_000] = (it[290_000].toInt() xor 1).toByte() })
        val moved = moveIn(source.addOnPhone("primary:Pictures/IMG_1.jpg", content).first)
        assertFalse(moved.alreadyThere)
        assertBytes("the new copy", content, h.plaintext(moved.file.path))
    }

    @Test
    fun an_entry_waiting_to_be_deleted_does_not_stand_in_for_the_file() {
        val state = AppState(h.app).also { it.enterVault() }
        val old = moveIn(source.addOnPhone(camera, content).first).file.path
        state.gallery.deleteLater(state, setOf(old))
        // The Undo window goes on behind the lock screen.
        state.lock()
        h.unlock()
        val moved = moveIn(source.addOnPhone("primary:Pictures/IMG_1.jpg", content).first)
        assertNotEquals(old, moved.file.path)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMinutes(1))
        VaultHarness.awaitMain("the delete") { !File(old).exists() }
        assertBytes("what was moved in", content, h.plaintext(moved.file.path))
    }

    @Test
    fun after_undo_an_entry_counts_again() {
        val state = AppState(h.app).also { it.enterVault() }
        val old = moveIn(source.addOnPhone(camera, content).first).file.path
        state.gallery.deleteLater(state, setOf(old))
        state.gallery.undoDelete()
        assertTrue(moveIn(source.addOnPhone("primary:Pictures/IMG_1.jpg", content).first).alreadyThere)
    }

    // ───────── A kill in between ─────────

    @Test
    fun a_kill_before_the_original_is_deleted_is_mended_by_moving_it_in_again() {
        val (uri, item) = source.addOnPhone(camera, content)
        runBlocking { h.vault.importMedia(uri).getOrThrow() }
        assertFalse(item.gone)
        h.newProcess()
        h.unlock()
        val again = moveIn(uri)
        assertTrue(again.alreadyThere)
        assertTrue(item.gone)
        assertEquals(1, h.list().size)
    }

    @Test
    fun what_a_killed_import_leaves_is_swept_and_nothing_else() {
        val path = moveIn(source.addOnPhone(camera, content).first).file.path
        val kept = h.filesOnDisk()
        assertEquals("the file, its name and where it came from", 3, kept.size)
        val dead = "11111111-2222-3333-4444-555555555555.jpg"
        for (name in listOf(".tmp-$dead", "$dead.name", "$dead.meta", ".from-$dead")) File(h.mediaDir, name).writeBytes(ByteArray(40))
        h.newProcess()
        h.unlock()
        assertEquals(listOf(path), h.list().map { it.path })
        assertEquals(kept, h.filesOnDisk())
    }

    @Test
    fun deleting_a_file_takes_everything_about_it() {
        val path = moveIn(source.addOnPhone(camera, content).first).file.path
        runBlocking { h.vault.deleteMedia(path) }
        assertEquals(emptySet<String>(), h.filesOnDisk())
    }

    // ───────── There and back ─────────

    @Test
    fun a_file_moved_out_is_back_in_its_folder_with_its_name_and_date() {
        outside.dataFile = File.createTempFile("pending", null)
        val path = moveIn(source.addOnPhone(camera, content).first).file.path
        // The record has to last as long as the file does.
        h.newProcess()
        h.unlock()
        assertTrue(moveOut(path))
        val row = outside.visible.single()
        assertEquals("DCIM/Camera/", folderOf(row))
        assertEquals("IMG_1.jpg", row.name)
        assertBytes("the file", content, row.content.toByteArray())
        assertEquals(1_500_000_000_000L, outside.publishedDate)
        assertEquals("nothing stays in the vault", emptySet<String>(), h.filesOnDisk())
    }

    @Test
    fun a_photo_picked_in_a_gallery_app_is_moved_like_any_other() {
        moveOut(moveIn(source.addOnPhone(camera, content).first).file.path)
        val row = outside.visible.last()
        val moved = moveIn(row.uri)
        assertTrue(moved.originalRemoved)
        assertTrue(row.deleted)
        assertEquals("IMG_1.jpg", moved.file.originalName)
        assertBytes("in the vault", content, h.plaintext(moved.file.path))
    }

    @Test
    fun only_what_is_on_the_phone_counts_as_the_librarys_own() {
        fun item(uri: String) = h.vault.phoneItem(Uri.parse(uri))?.toString()
        val photos = "content://com.google.android.apps.photos.contentprovider/-1/1/"
        assertEquals("content://media/external/images/media/12", item("content://media/external/images/media/12"))
        assertEquals("content://media/1a2b-3c4d/video/media/7", item("content://media/1a2b-3c4d/video/media/7?a=b"))
        assertEquals("content://media/external/images/media/12", item(photos + "content%3A%2F%2Fmedia%2Fexternal%2Fimages%2Fmedia%2F12/ORIGINAL/NONE/image%2Fjpeg/99"))
        for (other in listOf(
            photos + "mediakey%3A%2Flocal%253Aabc/ORIGINAL/NONE/99",
            // Only Google Photos is known to wrap an address; from another app it is just a name.
            "content://some.gallery/content%3A%2F%2Fmedia%2Fexternal%2Fimages%2Fmedia%2F12",
            "content://media/picker/0/com.android.providers.media.photopicker/media/12",
            "content://media/external/file/12",
            "content://media/external/images/media",
            "file:///storage/emulated/0/DCIM/a.jpg",
        )) assertNull(other, item(other))
    }

    @Test
    fun the_folder_is_known_however_the_file_was_picked() {
        val image = source.addOnPhone("image:41", content, "a.jpg", FakeSource.MEDIA).first
        outside.index[image] = MediaStore.VOLUME_EXTERNAL_PRIMARY to "Pictures/Screenshots/"
        val onStorage = File(java.nio.file.Files.createTempDirectory("storage").toFile(), "emulated/0/Download/HidaMoveTest/g.pdf")
        onStorage.parentFile!!.mkdirs()
        onStorage.writeText("open")
        val cases = listOf(
            image to "Pictures/Screenshots/",
            source.addOnPhone("raw:/storage/emulated/0/Download/Bank/b.pdf", Samples.text(50), authority = FakeSource.DOWNLOADS).first to "Download/Bank/",
            source.addOnPhone("msf:12", Samples.text(51), "c.pdf", FakeSource.DOWNLOADS).first to "Download/",
            source.addOnPhone("msf:13", Samples.text(61), "g.pdf", FakeSource.DOWNLOADS).also { it.second.onStorage = onStorage }.first to "Download/HidaMoveTest/",
            source.addOnPhone("home:Tax/d.pdf", Samples.text(52)).first to "Documents/Tax/",
            source.addOnPhone("primary:Download/e.jpg", Samples.jpeg(53)).first to "Download/",
            source.addOnPhone("primary:Music/f.mp3", "ID3".toByteArray() + Samples.bytes(54)).first to "Music/",
        )
        for ((uri, folder) in cases) {
            assertTrue(folder, moveOut(moveIn(uri).file.path))
            assertEquals(uri.toString(), folder, folderOf(outside.visible.last()))
        }
    }

    @Test
    fun a_file_whose_folder_is_closed_to_hida_goes_to_restored() {
        val cases = listOf(
            // Another app's folder, a picture among the music, the top of the storage, a folder MediaStore turns down.
            "primary:Android/media/com.whatsapp/a.jpg", "primary:Music/b.jpg", "primary:c.jpg", "primary:DCIM/Closed/d.jpg",
        )
        outside.refusedFolders = setOf("DCIM/Closed/")
        for ((i, id) in cases.withIndex()) {
            assertTrue(id, moveOut(moveIn(source.addOnPhone(id, Samples.jpeg(5_000 + i)).first).file.path))
            assertEquals(id, "Pictures/Restored", folderOf(outside.visible.last()))
        }
        assertEquals(cases.size, outside.rows.size)
    }

    @Test
    fun a_file_from_an_sd_card_that_is_gone_goes_to_the_same_folder_on_the_phone() {
        assertTrue(moveOut(moveIn(source.addOnPhone("1A2B-3C4D:DCIM/Trip/a.jpg", content).first).file.path))
        assertEquals("DCIM/Trip/", folderOf(outside.visible.single()))
    }

    @Test
    fun a_path_tells_storage_and_folder_under_every_name_android_has_for_it() {
        fun place(path: String) = app.hida.vault.core.FileOrigin.placeOf(path)
        for (mount in listOf("/storage/emulated/0", "/mnt/user/0/emulated/0", "/mnt/pass_through/0/emulated/0", "/data/media/0", "/storage/emulated/10"))
            assertEquals(mount, "external_primary" to "Download/My files/", place("$mount/Download/My files/a.pdf"))
        for (mount in listOf("/storage/1A2B-3C4D", "/mnt/media_rw/1A2B-3C4D", "/mnt/user/0/1A2B-3C4D"))
            assertEquals(mount, "1a2b-3c4d" to "DCIM/", place("$mount/DCIM/a.jpg"))
        for (path in listOf("/storage/emulated/0/a.pdf", "pipe:[123]", "/data/user/0/com.app/cache/a.pdf", "/storage/emulated/0/Download/../../a/b"))
            assertNull(path, place(path))
    }

    @Test
    fun a_folder_that_climbs_out_is_not_recorded() {
        assertNull(app.hida.vault.core.FileOrigin.cleanFolder("DCIM/../../data"))
        assertNull(app.hida.vault.core.FileOrigin.cleanFolder("/"))
        assertEquals("DCIM/My Trip/", app.hida.vault.core.FileOrigin.cleanFolder("/DCIM//My Trip"))
    }

    // ───────── The place it was taken ─────────

    private fun allowLocations() =
        org.robolectric.Shadows.shadowOf(h.app).grantPermissions(android.Manifest.permission.ACCESS_MEDIA_LOCATION)

    /** Every kind of file Android blanks, whole and as it hands it over: name, whole, blanked. */
    private val located = listOf(
        Triple("a.jpg", Samples.locatedJpeg(false), Samples.locatedJpeg(true)),
        Triple("b.jpg", Samples.jpegWithXmp(false), Samples.jpegWithXmp(true)),
        Triple("c.mp4", Samples.locatedMp4(false), Samples.locatedMp4(true)),
        Triple("d.mp4", Samples.taggedMp4(false), Samples.taggedMp4(true)),
    )

    @Test
    fun a_file_whose_location_android_hides_is_not_moved() {
        for ((name, _, blanked) in located) {
            val (uri, item) = source.addOnPhone("primary:DCIM/$name", blanked)
            val result = runBlocking { h.vault.moveIn(uri) }
            assertTrue(name, result.exceptionOrNull() is app.hida.vault.core.LocationHiddenException)
            assertFalse(name, item.gone)
        }
        assertEquals("no copy without its location either", emptySet<String>(), h.filesOnDisk())
    }

    @Test
    fun a_file_with_its_location_or_without_any_is_moved() {
        val none = listOf(Triple("e.jpg", Samples.jpeg(5_000), null), Triple("f.mp4", Samples.mp4(5_000), null))
        for ((name, whole, _) in located + none) {
            val (uri, item) = source.addOnPhone("primary:DCIM/$name", whole)
            val moved = moveIn(uri)
            assertTrue(name, moved.originalRemoved && item.gone)
            assertBytes(name, whole, h.plaintext(moved.file.path))
        }
    }

    /** A picked document that the media library knows. */
    private fun indexed(id: Int, name: String, bytes: ByteArray, folder: String = "DCIM/Camera/"): Pair<Uri, FakeSource.Item> =
        source.addOnPhone("image:$id", bytes, name, FakeSource.MEDIA).also { (uri, _) ->
            outside.index[uri] = MediaStore.VOLUME_EXTERNAL_PRIMARY to folder
        }

    @Test
    fun a_file_that_really_has_a_blank_location_is_moved_like_any_other() {
        for (permission in listOf(android.Manifest.permission.ACCESS_MEDIA_LOCATION, android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) {
            val shadow = org.robolectric.Shadows.shadowOf(h.app)
            shadow.grantPermissions(permission)
            for ((i, file) in located.withIndex()) {
                val (name, _, blanked) = file
                for ((uri, item) in listOf(indexed(70 + i, name, blanked), source.addOnPhone("primary:Pictures/$name", blanked))) {
                    assertTrue("$permission $name", moveIn(uri).originalRemoved && item.gone)
                }
            }
            assertEquals("one of each", located.size, h.list().size)
            shadow.denyPermissions(permission)
        }
    }

    @Test
    fun a_permission_given_while_the_file_was_read_proves_nothing() {
        val (uri, item) = indexed(80, "a.jpg", located[0].third)
        item.at = 0
        item.onAt = { allowLocations() }
        assertTrue(runBlocking { h.vault.moveIn(uri) }.exceptionOrNull() is app.hida.vault.core.LocationHiddenException)
        assertFalse(item.gone)
    }

    @Test
    fun a_blank_location_under_downloads_leaves_one_file_and_that_outside() {
        allowLocations()
        val (uri, item) = source.addOnPhone("msf:82", located[0].third, "c.jpg", FakeSource.DOWNLOADS)
        val error = runBlocking { h.vault.moveIn(uri) }.exceptionOrNull() as app.hida.vault.core.LocationHiddenException
        assertTrue(error.fromDownloads)
        assertFalse(item.gone)
        assertEquals(emptySet<String>(), h.filesOnDisk())
    }

    @Test
    fun a_cloud_photo_with_a_blank_location_comes_in_and_stays_there() {
        val (uri, item) = source.addOnPhone("77", located[0].third, "cloud.jpg", FakeSource.CLOUD)
        assertFalse(moveIn(uri).originalRemoved)
        assertFalse(item.gone)
    }

    @Test
    fun a_blank_copy_of_a_file_the_vault_has_whole_is_no_second_entry() {
        allowLocations()
        for ((i, file) in located.withIndex()) {
            val (name, whole, blanked) = file
            val first = moveIn(source.addOnPhone("primary:DCIM/$name", whole).first)
            val (uri, item) = indexed(90 + i, name, blanked, "Pictures/Restored/")
            val again = moveIn(uri)
            assertTrue(name, again.alreadyThere && item.gone)
            assertEquals(name, first.file.path, again.file.path)
            assertBytes(name, whole, h.plaintext(first.file.path))
        }
        assertEquals(located.size, h.list().size)
    }

    @Test
    fun a_mended_photo_goes_back_to_where_the_real_one_was() {
        allowLocations()
        outside.dataFile = File.createTempFile("pending", null)
        val (name, whole, blanked) = located[0]
        val (copy, copyItem) = indexed(41, name, blanked, "Pictures/Restored/")
        copyItem.modified = 1_700_000_000_000L
        val old = moveIn(copy).file.path
        val (uri, _) = indexed(42, name, whole)
        assertEquals(old, moveIn(uri).file.path)
        h.newProcess()
        h.unlock()
        assertTrue(moveOut(old))
        val row = outside.visible.single()
        assertEquals("DCIM/Camera/", folderOf(row))
        assertEquals(1_500_000_000_000L, outside.publishedDate)
        assertBytes("the file", whole, row.content.toByteArray())
        assertEquals("nothing stays in the vault", emptySet<String>(), h.filesOnDisk())
    }

    @Test
    fun a_mend_that_fails_leaves_the_old_copy_and_the_original() {
        allowLocations()
        val (name, whole, blanked) = located[0]
        val old = moveIn(indexed(41, name, blanked, "Pictures/Restored/").first).file.path
        // Nothing can take the place of the old record.
        val record = File(h.mediaDir, ".from-${File(old).name}")
        record.delete()
        File(record, "in the way").mkdirs()
        val (uri, item) = indexed(42, name, whole)
        assertTrue(runBlocking { h.vault.moveIn(uri) }.isFailure)
        assertFalse(item.gone)
        assertBytes("the old copy", blanked, h.plaintext(old))
        assertEquals(1, h.list().size)
    }

    @Test
    fun moving_the_original_in_mends_an_old_copy_that_lost_its_location() {
        allowLocations()
        for ((i, file) in located.withIndex()) {
            val (name, whole, blanked) = file
            // What the old Hida left: the copy from Android's photo picker inside, the original outside.
            val old = moveIn(indexed(50 + i, "1000074652.${name.substringAfter('.')}", blanked).first).file
            val count = h.list().size
            val (uri, item) = source.addOnPhone("primary:DCIM/$name", whole)
            val moved = moveIn(uri)
            assertTrue(name, moved.alreadyThere && item.gone)
            assertEquals(name, old.path, moved.file.path)
            assertEquals("the number the photo picker gave is no name", name, moved.file.originalName)
            assertEquals(name, old.lastModified, moved.file.lastModified)
            assertEquals(name, count, h.list().size)
            assertBytes(name, whole, h.plaintext(moved.file.path))
        }
    }

    @Test
    fun an_old_copy_of_another_file_is_not_replaced() {
        allowLocations()
        val (_, whole, blanked) = located[0]
        val old = moveIn(indexed(60, "x.jpg", blanked).first).file
        val other = whole.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertFalse(moveIn(source.addOnPhone("primary:DCIM/y.jpg", other).first).alreadyThere)
        assertBytes("the old one", blanked, h.plaintext(old.path))
    }

    @Test
    fun the_gallery_asks_about_hidden_locations_once() {
        val state = AppState(h.app).also { it.enterVault() }
        val ui = state.gallery
        val (hidden, item) = source.addOnPhone("primary:DCIM/a.jpg", located[0].third)
        val (plain, item2) = source.addOnPhone(camera, content)
        state.importInto(listOf(hidden, plain), GalleryTab.Photos, null)
        VaultHarness.awaitMain("the question") { ui.locationHidden != null }
        assertEquals(listOf(hidden), ui.locationHidden?.uris)
        assertTrue(item2.gone)
        ui.locationHidden = null
        state.importInto(listOf(hidden), GalleryTab.Photos, null, askedForLocation = true)
        VaultHarness.awaitMain("the message") { state.toaster.current?.second?.startsWith("Nothing was moved") == true }
        assertNull(ui.locationHidden)
        assertFalse(item.gone)
        assertEquals(1, h.list().size)
    }

    @Test
    fun the_gallery_does_not_ask_for_what_would_not_help() {
        val state = AppState(h.app).also { it.enterVault() }
        val (uri, item) = source.addOnPhone("msf:9", located[0].third, "a.jpg", FakeSource.DOWNLOADS)
        state.importInto(listOf(uri), GalleryTab.Photos, null)
        VaultHarness.awaitMain("the message") { state.toaster.current?.second?.contains("not Downloads") == true }
        assertNull(state.gallery.locationHidden)
        assertFalse(item.gone)
    }

    // ───────── What the user is told ─────────

    @Test
    fun the_gallery_moves_files_into_the_open_folder_and_says_so() {
        val state = AppState(h.app).also { it.enterVault() }
        val folder = runBlocking { h.vault.createFolder("Trip", "gallery") }
        val picked = listOf(source.addOnPhone(camera, content), source.addOnPhone("primary:Pictures/b.jpg", Samples.jpeg(900)))
        val ui = state.gallery
        state.importInto(picked.map { it.first }, GalleryTab.Photos, folder.id)
        VaultHarness.awaitMain("the job to end") { ui.job == null }
        assertTrue(picked.all { it.second.gone })
        assertEquals(listOf(folder.id, folder.id), h.list().map { it.folderId })
    }

    @Test
    fun the_message_says_what_happened() {
        val file = moveIn(source.addOnPhone(camera, content).first).file
        fun m(there: Boolean = false, gone: Boolean = true) = MovedIn(file, there, gone)
        fun say(vararg moved: MovedIn, picked: Int = moved.size, tab: GalleryTab = GalleryTab.Photos, stopped: Boolean = false) =
            moveInMessage(moved.toList(), picked, tab, stopped)
        assertEquals("Moved 1 file into the vault", say(m()))
        assertEquals("Moved 2 files into the vault. 1 was already there", say(m(), m(), m(there = true)))
        assertEquals("Already in the vault: 1 file", say(m(there = true)))
        assertEquals("Moved 1 file into the vault. See Gallery", say(m(), tab = GalleryTab.Docs))
        assertEquals("Moved 2 files into the vault. Couldn’t delete 1 original, so it is still outside", say(m(), m(gone = false)))
        assertEquals("Moved 1 file into the vault. 2 couldn’t be moved", say(m(), picked = 3))
        assertEquals("Moved 1 file into the vault. Stopped", say(m(), picked = 3, stopped = true))
        assertEquals("Couldn’t move the files in", say(picked = 2))
        assertEquals("Nothing was moved, so no location is lost", moveInMessage(emptyList(), 2, GalleryTab.Photos, false, hidden = 2))
        assertEquals("Moved 1 file into the vault. 1 stayed outside, so its location isn’t lost", moveInMessage(listOf(m()), 2, GalleryTab.Photos, false, hidden = 1))
        assertEquals(
            "Nothing was moved, so no location is lost. Pick it from your phone’s storage, not Downloads",
            moveInMessage(emptyList(), 1, GalleryTab.Photos, false, hidden = 1, fromDownloads = 1),
        )
        assertEquals(
            "Nothing was moved, so no location is lost. Pick those under Downloads from your phone’s storage instead",
            moveInMessage(emptyList(), 2, GalleryTab.Photos, false, hidden = 2, fromDownloads = 1),
        )
    }
}
