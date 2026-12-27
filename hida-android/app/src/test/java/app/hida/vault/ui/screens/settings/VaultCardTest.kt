package app.hida.vault.ui.screens.settings

import app.hida.vault.core.MediaFile
import app.hida.vault.core.Vault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultCardTest {
    private fun file(name: String, video: Boolean = false, audio: Boolean = false, document: Boolean = false) = MediaFile(
        path = name, name = name, originalName = name, ext = "bin", isVideo = video, isAudio = audio, isDocument = document,
        isMotionPhoto = false, lastModified = 0, size = 1016, folderId = null,
    )

    @Test fun countsEachKindOnceAndLeavesOutThoseThereAreNoneOf() {
        val files = listOf(file("a"), file("b"), file("c", video = true), file("d", document = true))
        val held = vaultContents(files)
        assertEquals(4, held.count)
        assertEquals(listOf(VaultKind.Photos to 2, VaultKind.Videos to 1, VaultKind.Documents to 1), held.kinds)
        assertEquals("what the files are, not what they take encrypted", files.sumOf { it.contentSize }, held.bytes)
    }

    @Test fun anEmptyVaultHoldsNothingToShow() {
        val held = vaultContents(emptyList())
        assertEquals(0, held.count)
        assertTrue(held.kinds.isEmpty())
    }

    @Test fun saysWhenTheVaultWillLock() {
        assertEquals("Locks itself after 30 seconds", lockLine(30_000L))
        assertEquals("Locks itself when the phone locks", lockLine(Vault.SESSION_TIMEOUT_LOCK_ON_DEVICE))
        // A time that is not on the list is told as it is, not as the default.
        assertEquals("Locks itself after 15 minutes", lockLine(900_000L))
        assertEquals("Locks itself after 45 seconds", lockLine(45_000L))
    }
}
