package net.seilent.funecomp.push

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

fun syncedWrite(f: File, text: String, dir: File, dirSync: (File) -> Unit) {
    val tmp = File(f.path + ".tmp")
    FileOutputStream(tmp).use { o ->
        o.write(text.toByteArray())
        o.fd.sync()
    }
    if (!tmp.renameTo(f)) throw IOException("rename ${tmp.name}")
    dirSync(dir)
}
