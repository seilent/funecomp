package net.seilent.funecomp

import android.app.Application
import android.content.Context
import net.seilent.funekit.core.Host
import net.seilent.funekit.core.JvmSys

class FuneComp : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Host.install(JvmSys)
    }
}
