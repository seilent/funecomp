package net.seilent.funecomp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import net.seilent.funekit.screens.host.Bleed
import net.seilent.funekit.screens.host.HostBox

@Composable
fun LoginPage(
    name: String,
    host: String,
    onBack: () -> Unit,
    edges: () -> Bleed = rememberHostEdges(),
    headerDrop: Int = 0,
    ime: WindowInsets = WindowInsets.ime,
    web: (@Composable () -> Unit)? = null,
) {
    HostBox(edges = edges, headerDrop = headerDrop) { fits, bleed, _ ->
        val insets = remember(bleed) { WindowInsets(bleed.left, bleed.top, bleed.right, bleed.bottom) }
        InFitUi(fits.page, bleed) {
            val ui = LocalUi.current
            HubPage(name, onBack, count = host, keepEnd = true) {
                Box(Modifier.fillMaxSize().padding(top = ui.px(ui.contentTop).dp()).windowInsetsPadding(remember(ime, insets) { ime.exclude(insets) }).testTag("login.web")) {
                    web?.invoke()
                }
            }
        }
    }
}
