package net.seilent.funecomp

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.BELOW_LEVEL
import net.seilent.funecomp.ui.LEVEL_KEY
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.NOTIFICATION
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h960dp-420dpi")
class NotificationPageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var shell: Shell
    private val kit = KitSettings(rule) { shell }

    private fun start(pages: List<Page>): SimControl {
        val c = SimControl("v1")
        shell = Shell(Nav(pages))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.requiredSize(411.dp, 960.dp)) { App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell) }
        }
        settle(1000)
        return c
    }

    private fun settle(ms: Long) {
        rule.waitForIdle()
        var left = ms
        while (left > 0) {
            val step = minOf(16L, left)
            val target = SystemClock.elapsedRealtime() + step
            rule.mainClock.advanceTimeBy(step)
            val now = SystemClock.elapsedRealtime()
            if (now < target) ShadowSystemClock.advanceBy(Duration.ofMillis(target - now))
            left -= step
        }
        rule.waitForIdle()
    }

    private fun tap(key: String) {
        rule.mainClock.autoAdvance = true
        kit.show(key)
        rule.mainClock.autoAdvance = false
        kit.tap(key)
        settle(600)
    }

    @Test
    fun theConnectionRowOpensTheNotificationPageAndAChoiceReListsItsRows() {
        val c = start(listOf(Page.Home, Page.Connection))
        rule.onNodeWithTag("conn.notification").performClick()
        settle(1000)
        assertEquals(Page.Notification, shell.nav.top)
        assertEquals(NOTIFICATION, kit.model.id.header)
        assertEquals(listOf(LinkNotice.BATTERY, LEVEL_KEY, net.seilent.funecomp.ui.NOTICE_KEY), kit.shown().map { it.key })
        tap(LinkNotice.BATTERY)
        assertTrue(kit.sheet)
        assertEquals("dap battery", kit.menu.title)
        assertEquals(listOf(LinkNotice.ALWAYS, "below level", LinkNotice.OFF), kit.menu.items.map { it.lowercase() })
        kit.pick(0)
        settle(600)
        assertEquals(LinkNotice.ALWAYS, c.notifyBatteryValue)
        assertEquals(listOf(LinkNotice.BATTERY, net.seilent.funecomp.ui.NOTICE_KEY), kit.shown().map { it.key })
    }

    @Test
    fun theLevelSheetListsFiveToFiftyAndAPickedLevelStaysAcrossAlways() {
        val c = start(listOf(Page.Home, Page.Connection, Page.Notification))
        assertEquals(Page.Notification, shell.nav.top)
        tap(LEVEL_KEY)
        assertTrue(kit.sheet)
        assertEquals("level", kit.menu.title)
        assertEquals((5..50 step 5).map { "$it%" }, kit.menu.items)
        assertEquals(listOf(2, 2), listOf(kit.menu.mark, kit.menu.focus.row))
        kit.pick("40%")
        settle(600)
        assertFalse(kit.sheet)
        assertEquals(40, c.notifyLevelValue)
        assertEquals("40%", kit.value(LEVEL_KEY))
        tap(LinkNotice.BATTERY)
        assertEquals("dap battery", kit.menu.title)
        kit.pick(LinkNotice.ALWAYS)
        settle(600)
        assertEquals(listOf(LinkNotice.BATTERY, net.seilent.funecomp.ui.NOTICE_KEY), kit.shown().map { it.key })
        tap(LinkNotice.BATTERY)
        assertEquals("dap battery", kit.menu.title)
        kit.pick(BELOW_LEVEL)
        settle(600)
        assertEquals(LinkNotice.BELOW, c.notifyBatteryValue)
        assertEquals(40, c.notifyLevelValue)
        assertEquals("40%", kit.value(LEVEL_KEY))
    }

    @Test
    fun aDapBatteryWordPickedByFingerOnTheDrawnSheetStoresItAndHidesTheLevelRow() {
        val c = start(listOf(Page.Home, Page.Connection, Page.Notification))
        assertEquals(LinkNotice.BELOW, c.notifyBatteryValue)
        pickByFinger(LinkNotice.BATTERY, LinkNotice.ALWAYS)
        assertEquals(LinkNotice.ALWAYS, c.notifyBatteryValue)
        assertEquals(LinkNotice.ALWAYS, kit.value(LinkNotice.BATTERY))
        assertEquals(listOf(LinkNotice.BATTERY, net.seilent.funecomp.ui.NOTICE_KEY), kit.shown().map { it.key })
    }

    @Test
    fun aLevelPickedByFingerOnTheDrawnSheetStoresIt() {
        val c = start(listOf(Page.Home, Page.Connection, Page.Notification))
        assertEquals(LinkNotice.LEVEL, c.notifyLevelValue)
        pickByFinger(LEVEL_KEY, "40%")
        assertEquals(40, c.notifyLevelValue)
        assertEquals("40%", kit.value(LEVEL_KEY))
    }

    @Test
    fun aLinkNoticeTapByFingerOpensTheChannelSettingsOnceAndNoSheet() {
        val c = start(listOf(Page.Home, Page.Connection, Page.Notification))
        assertEquals(net.seilent.funecomp.ui.NOTICE_SUB, kit.row(net.seilent.funecomp.ui.NOTICE_KEY).sub)
        tapByFinger(net.seilent.funecomp.ui.NOTICE_KEY)
        assertEquals(1, c.noticeOpens)
        assertTrue("the tap opens no sheet", (shell.nav.pages.overlay == null))
        assertEquals(Page.Notification, shell.nav.top)
    }

    private class Drawn(
        val block: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit,
        val reads: List<Any>,
        val origin: androidx.compose.ui.geometry.Offset,
    )

    private val applied = java.util.concurrent.CopyOnWriteArrayList<Any>()
    private var drawn: Drawn? = null
    private var page: androidx.compose.ui.graphics.ImageBitmap? = null

    private val childrenOf: java.lang.reflect.Method by lazy {
        rule.onNode(androidx.compose.ui.test.isRoot()).fetchSemanticsNode().layoutInfo.javaClass.methods.first { it.name.startsWith("getChildren") && (it.parameterCount == 0) && List::class.java.isAssignableFrom(it.returnType) }
    }

    private fun frame() {
        rule.mainClock.advanceTimeByFrame()
        val lag = rule.mainClock.currentTime - SystemClock.uptimeMillis()
        if (lag > 0) ShadowSystemClock.advanceBy(Duration.ofMillis(lag))
        rule.waitForIdle()
        rule.runOnUiThread { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications() }
    }

    private fun kids(n: androidx.compose.ui.layout.LayoutInfo): List<androidx.compose.ui.layout.LayoutInfo> =
        (childrenOf.invoke(n) as List<*>).filterIsInstance<androidx.compose.ui.layout.LayoutInfo>()

    @Suppress("UNCHECKED_CAST")
    private fun menuCanvas(): Pair<androidx.compose.ui.layout.LayoutInfo, androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit>? {
        val found = mutableListOf<Pair<androidx.compose.ui.layout.LayoutInfo, Any>>()
        val todo = ArrayDeque(listOf(rule.onNode(androidx.compose.ui.test.isRoot()).fetchSemanticsNode().layoutInfo))
        while (todo.isNotEmpty()) {
            val n = todo.removeFirst()
            for (info in n.getModifierInfo()) {
                val v = info.modifier as? androidx.compose.ui.platform.InspectableValue ?: continue
                if (v.nameFallback != "drawBehind") continue
                val d = v.inspectableElements.firstOrNull { it.name == "onDraw" }?.value ?: continue
                if (d.javaClass.name.startsWith(MENU_LAYER)) found += n to d
            }
            todo += kids(n)
        }
        check(found.size <= 1) { "${found.size} menu overlay canvases" }
        return found.firstOrNull()?.let { (n, d) -> n to (d as androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) }
    }

    private fun drawOf(n: androidx.compose.ui.layout.LayoutInfo, block: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit): Drawn {
        val image = page?.takeIf { it.width == n.width && it.height == n.height } ?: androidx.compose.ui.graphics.ImageBitmap(n.width, n.height).also { page = it }
        val size = androidx.compose.ui.geometry.Size(n.width.toFloat(), n.height.toFloat())
        val reads = mutableListOf<Any>()
        rule.runOnUiThread {
            androidx.compose.runtime.snapshots.Snapshot.observe(readObserver = { reads += it }) {
                androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(rule.density, androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(image), size) {
                    drawRect(androidx.compose.ui.graphics.Color.Transparent, blendMode = androidx.compose.ui.graphics.BlendMode.Clear)
                    block()
                }
            }
        }
        return Drawn(block, reads, n.coordinates.localToRoot(androidx.compose.ui.geometry.Offset.Zero))
    }

    private fun redraw(): Boolean {
        val (n, block) = menuCanvas() ?: return false
        val fresh = applied.toList().also { applied.clear() }
        val last = drawn
        if ((last != null) && (last.block === block) && last.reads.none { r -> fresh.any { it === r } }) return false
        drawn = drawOf(n, block)
        return true
    }

    private fun inked(p: Int): Boolean = ((p ushr 24) > INK) && (maxOf(p shr 16 and 0xFF, p shr 8 and 0xFF, p and 0xFF) > INK)

    private fun words(d: Drawn, panelTop: Int, panelBottom: Int): List<androidx.compose.ui.geometry.Rect> {
        val image = checkNotNull(page)
        val w = image.width
        val y1 = minOf(panelBottom, image.height)
        check(panelTop in 0 until y1) { "no panel at $panelTop to $y1" }
        val px = IntArray(w * image.height)
        image.readPixels(px)
        val out = mutableListOf<androidx.compose.ui.geometry.Rect>()
        var top = -1
        var x0 = w
        var x1 = -1
        for (y in panelTop..y1) {
            var a = -1
            var b = -1
            if (y < y1) {
                for (x in 0 until w) {
                    if (!inked(px[y * w + x])) continue
                    if (a < 0) a = x
                    b = x
                }
            }
            if (b >= 0) {
                if (top < 0) top = y
                x0 = minOf(x0, a)
                x1 = maxOf(x1, b)
            } else if (top >= 0) {
                out += androidx.compose.ui.geometry.Rect(d.origin.x + x0, d.origin.y + top, d.origin.x + x1 + 1, d.origin.y + y)
                top = -1
                x0 = w
                x1 = -1
            }
        }
        return out
    }

    private fun pickByFinger(key: String, word: String) {
        val watch = androidx.compose.runtime.snapshots.Snapshot.registerApplyObserver { changed, _ -> applied.addAll(changed) }
        try {
            rule.mainClock.autoAdvance = true
            kit.show(key)
            rule.mainClock.autoAdvance = false
            kit.tap(key)
            var n = 0
            while (shell.nav.pages.overlay == null) {
                assertTrue("premise: the $key tap opens its sheet within $OPEN_FRAMES frames", (++n <= OPEN_FRAMES))
                frame()
            }
            val o = checkNotNull(shell.nav.pages.overlay)
            assertTrue("premise: the $key sheet is a kit value sheet", kit.sheet)
            checkNotNull(menuCanvas()) { "no menu overlay canvas in the layout tree" }
            redraw()
            n = 0
            while (o.moving(rule.mainClock.currentTime)) {
                assertTrue("the $key sheet rises within $RISE_FRAMES frames", (n < RISE_FRAMES))
                frame()
                assertTrue("rise frame $n of the $key sheet: the sheet draws", redraw())
                n++
            }
            assertTrue("premise: the $key sheet rises over frames", (n > 1))
            val shown = words(checkNotNull(drawn), kit.menu.panelTop, kit.menu.bottomPx)
            assertEquals("the title and every word of the $key sheet are drawn", kit.menu.items.size + 1, shown.size)
            val i = kit.menu.items.indexOf(word)
            check(i >= 0) { "no item $word in ${kit.menu.items}" }
            kit.tapAt(shown[1 + i].center)
            n = 0
            while (shell.nav.pages.overlay === o) {
                assertTrue("the $word pick closes the $key sheet within $CLOSE_FRAMES frames", (++n <= CLOSE_FRAMES))
                frame()
            }
            repeat(REST_FRAMES) { frame() }
        } finally {
            watch.dispose()
        }
    }

    private fun tapByFinger(key: String) {
        rule.mainClock.autoAdvance = true
        kit.show(key)
        rule.mainClock.autoAdvance = false
        kit.tap(key)
        repeat(REST_FRAMES) { frame() }
    }

    private companion object {
        const val MENU_LAYER = "net.seilent.funekit.kit.MenuLayerKt"
        const val INK = 0x60
        const val OPEN_FRAMES = 10
        const val RISE_FRAMES = 20
        const val CLOSE_FRAMES = 120
        const val REST_FRAMES = 40
    }
}
