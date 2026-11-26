package net.seilent.funecomp

import org.junit.Assert.assertTrue
import java.io.File
import java.security.MessageDigest
import java.util.Properties

fun cacheFile(dir: File, key: String, ext: String) = File(dir, MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(20) + ext)

fun props(f: File) = Properties().apply { f.reader(Charsets.UTF_8).use { load(it) } }

fun without(f: File, vararg names: String) {
    val p = props(f)
    names.forEach { p.remove(it) }
    f.writer(Charsets.UTF_8).use { p.store(it, null) }
}

fun jam(f: File): File = File(f.path + ".tmp").also { assertTrue("premise: a directory at ${it.name} fails the save", it.mkdirs()) }
