package net.seilent.funecomp

import android.app.Application
import android.content.Context
import net.seilent.funekit.screens.AndroidScreens

class FuneComp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        AndroidScreens.install(this)
    }
}
