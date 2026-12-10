package net.seilent.funecomp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import net.seilent.funekit.screens.host.HostBox

@Composable
fun LoginPage(
    name: String,
    host: String,
    onBack: () -> Unit,
    insets: WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
    headerDrop: Int = 0,
    ime: WindowInsets = WindowInsets.ime,
    web: (@Composable () -> Unit)? = null,
) {
    HostBox(insets = insets, headerDrop = headerDrop) { fits, bleed, _ ->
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
