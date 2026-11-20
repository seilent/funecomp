package net.seilent.funecomp.linkapi

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class Epoch(private val file: File?) {
    var value = 0L
        private set
    private var seen = false
    private var store: String? = null
    private var boot: Long? = null

    fun hello(store: String?, boot: Long?): Boolean {
        val step = !seen || boot == null || store != this.store || boot != this.boot
        seen = true
        this.store = store
        this.boot = boot
        if (step) step()
        return step
    }

    private fun step() {
        val kept = file?.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0L
        value = maxOf(kept, value) + 1
        val f = file ?: return
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, "${f.name}.tmp")
        tmp.writeText(value.toString())
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        const val FILE = "epoch"
    }
}
