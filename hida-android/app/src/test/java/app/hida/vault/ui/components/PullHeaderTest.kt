package app.hida.vault.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a page's title answers the scrolling under it. */
class PullHeaderTest {
    private fun header(reach: Float = 200f) = PullHeaderState(CoroutineScope(Dispatchers.Unconfined)).also { it.reach = reach }

    private fun PullHeaderState.up(by: Float) = connection.onPreScroll(Offset(0f, -by), NestedScrollSource.UserInput).y
    private fun PullHeaderState.down(by: Float, source: NestedScrollSource = NestedScrollSource.UserInput) =
        connection.onPostScroll(Offset.Zero, Offset(0f, by), source).y

    @Test fun atRestTheRowsMoveAtOnce() {
        val header = header()
        assertEquals(0f, header.pulled, 0f)
        assertEquals(0f, header.up(60f), 0f)
    }

    @Test fun aFingerDrawsItOutAndItResistsMoreTheFurtherItIs() {
        val header = header()
        assertEquals(80f, header.down(80f), 0.001f)
        val little = header.pulled
        assertTrue(little > 0f)
        header.down(80f)
        assertTrue(header.pulled - little < little)
        repeat(100) { header.down(500f) }
        assertTrue(header.pulled <= 1f)
    }

    @Test fun aFlingNeverDrawsItOut() {
        val header = header()
        assertEquals(0f, header.down(160f, NestedScrollSource.SideEffect), 0f)
        assertEquals(0f, header.pulled, 0f)
    }

    @Test fun pushedBackItGoesInBeforeTheRowsMove() {
        val header = header()
        header.down(80f)
        val out = header.pulled * 200f
        assertEquals(-out, header.up(out + 30f), 0.001f)
        assertEquals(0f, header.pulled, 0.001f)
    }

    @Test fun aWindowTooShortForItLeavesTheScrollingAlone() {
        val header = header(reach = 0f)
        assertEquals(0f, header.down(60f), 0f)
        assertEquals(0f, header.up(60f), 0f)
    }
}
