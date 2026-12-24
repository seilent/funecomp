package net.seilent.funecomp.push

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

fun syncedWrite(f: File, text: String, dir: File, dirSync: (File) -> Unit) = syncedWrite(f, text.toByteArray(), dir, dirSync)

fun syncedWrite(f: File, bytes: ByteArray, dir: File, dirSync: (File) -> Unit = {}) {
    val tmp = File(f.path + ".tmp")
    try {
        FileOutputStream(tmp).use { o ->
            o.write(bytes)
            o.fd.sync()
        }
        if (!tmp.renameTo(f)) throw IOException("rename ${tmp.name}")
    } catch (e: IOException) {
        tmp.delete()
        throw e
    }
    dirSync(dir)
}
