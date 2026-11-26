package net.seilent.funecomp

import android.os.Looper
import org.robolectric.Shadows.shadowOf

fun waitFor(ms: Long = 5000, cond: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (!cond()) {
        check(System.currentTimeMillis() < end) { "timed out" }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(20))
        Thread.sleep(20)
    }
}
