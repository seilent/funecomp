package net.seilent.funecomp

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import net.seilent.funecomp.ui.App
import net.seilent.funecomp.ui.Fits
import net.seilent.funecomp.ui.LinkView
import net.seilent.funecomp.ui.Nav
import net.seilent.funecomp.ui.Page
import net.seilent.funecomp.ui.Phase
import net.seilent.funecomp.ui.Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h1000dp-420dpi")
class ColumnTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun aLandscapeWindowDrawsHomeAcrossTheWholeWindow() {
        val c = SimControl("v1")
        val shell = Shell(Nav(listOf(Page.Home)))
        rule.setContent {
            Box(Modifier.requiredSize(960.dp, 411.dp).testTag("box")) {
                App(c.device, LinkView(Phase.LIVE, "V1", everLive = true), c, shell, insets = WindowInsets(0.dp, 0.dp, 0.dp, 0.dp))
            }
        }
        rule.waitForIdle()
        val box = rule.onNodeWithTag("box").fetchSemanticsNode()
        val home = rule.onNodeWithTag("home").fetchSemanticsNode().boundsInRoot
        val np = Fits(box.size.width, box.size.height, null).np.scale
        assertTrue("premise: the kit column is narrower than the window: ${np.widthPx} of ${box.size.width}", (np.widthPx < box.size.width))
        assertEquals(0f, home.left - box.boundsInRoot.left, 1f)
        assertEquals(box.size.width.toFloat(), home.width, 1f)
    }
}
