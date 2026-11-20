package net.seilent.funecomp

import net.seilent.funecomp.proto.gen.Enums
import net.seilent.funecomp.proto.gen.Tags
import net.seilent.funecomp.ui.DeviceRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeviceRowsTest {
    @Test
    fun theRowsAreTheSchemaWithTheirValuesAndLiveWords() {
        val c = SimControl("v1")
        val items = DeviceRows({ c.device }, c).rows()
        assertEquals(c.device.schema.rows, items.map { it.row })
        assertEquals(c.device.settings.values["scrobble"], items.single { it.key == "scrobble" }.value)
        assertNotNull(items.single { it.key == "rescan" }.live)
    }

    @Test
    fun aSetAnActionAndADraftGoThroughTheControl() {
        val c = SimControl("v1")
        val rows = DeviceRows({ c.device }, c)
        rows.set(listOf("scrobble" to "card"))
        assertEquals("card", rows.rows().single { it.key == "scrobble" }.value)
        assertTrue(rows.action("rescan"))
        assertEquals(listOf(Enums.ActionCmd.rescan to null), c.actions)
        assertTrue(rows.draft("btCodec", "aac"))
        assertEquals(Enums.DraftKind.btCodec, c.draftBodies.single().int(Tags.Draft.kind))
        assertFalse(rows.action("scrobble"))
        assertFalse(rows.draft("scrobble", "card"))
        assertEquals(1, c.actions.size)
        assertEquals(1, c.draftBodies.size)
    }
}
