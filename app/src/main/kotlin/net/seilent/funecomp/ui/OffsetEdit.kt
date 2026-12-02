package net.seilent.funecomp.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.seilent.funecomp.proto.State
import net.seilent.funecomp.state.OffsetSend
import net.seilent.funecomp.state.PhoneKey
import net.seilent.funekit.screens.host.MusicHost
import net.seilent.funekit.screens.music.nowplaying.OffsetSheet
import net.seilent.funekit.screens.music.nowplaying.OffsetEdit as KitOffsetEdit

private const val UNIT = "ms"

fun kitOffset(shell: Shell, control: Control, host: MusicHost<Screen>, track: Long, shown: Int, phone: PhoneKey? = null, hold: (Long?) -> Unit = {}, up: () -> Boolean): OffsetEdit {
    lateinit var e: OffsetEdit
    e = OffsetEdit(track, shown, control, { line, title -> shell.hostToast.show(SystemClock.uptimeMillis(), line, title) }, phone = phone, up = up, hold = hold, entered = { adjust ->
        val start = e.shown.toString()
        val opened = shell.sheet.openEntry(OffsetSend.TITLE, owner = e, closed = { host.fieldReturn(adjust) }) {
            Entry(start, unit = UNIT) { text ->
                if (text != start) {
                    val ms = OffsetSend.parse(text)
                    if (ms == null) {
                        shell.hostToast.show(SystemClock.uptimeMillis(), OffsetSend.TITLE, OffsetSend.RANGE)
                        return@Entry
                    }
                    e.typed(ms)
                }
                shell.sheet.close()
            }
        }
        if (!opened) host.fieldReturn(adjust)
    }) {
        if ((host.fieldSheet as? OffsetSheet)?.edit === e) host.fieldEnd()
    }
    if (phone == null) control.lyricsOffsetEdit(e)
    e.open()
    return e
}

@Stable
class OffsetEdit(
    val track: Long,
    shown: Int,
    private val control: Control,
    private val toast: (String, String) -> Unit = { _, _ -> },
    val phone: PhoneKey? = null,
    private val up: () -> Boolean = { false },
    private val hold: (Long?) -> Unit = {},
    private val entered: (Boolean) -> Unit = {},
    private val closed: () -> Unit = {},
) : KitOffsetEdit {
    private val send = OffsetSend(track, shown)
    private val main = Handler(Looper.getMainLooper())
    private var ended = false

    var shown by mutableIntStateOf(shown)
        private set
    override var editing by mutableStateOf(false)
        private set
    override val shownMs: Int get() = shown

    private fun ui(f: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) f() else main.post(f)
    }

    private fun sync() {
        shown = send.shown
        editing = send.editing
    }

    private fun run(o: OffsetSend.Out) {
        sync()
        if (o.held && phone == null && !ended) hold(track)
        o.toast?.let { code ->
            ui {
                toast(OffsetSend.TITLE, OffsetSend.toast(code))
                if (OffsetSend.closes(code)) end(true)
            }
        }
        val s = o.send ?: return
        val reply = { code: Int?, ms: Int? ->
            run(
                send.replied(
                    when {
                        code == null -> OffsetSend.Reply.Ok(ms ?: 0)
                        code < 0 -> OffsetSend.Reply.Lost
                        else -> OffsetSend.Reply.Failed(code)
                    },
                ),
            )
        }
        if (phone != null) control.phoneOffset(phone, s.ms, reply) else control.lyricsOffset(track, s.ms, reply)
    }

    fun open() = run(send.open())

    override fun begin() = run(send.begin())

    override fun step(d: Int) = run(send.step(d))

    override fun coarse(d: Int) = run(send.coarse(d))

    fun typed(ms: Int) = run(send.typed(ms))

    override fun keep() {
        send.keep()
        sync()
    }

    override fun restore() = run(send.restore())

    fun mark() = send.mark()

    fun state(s: State, mark: OffsetSend.Mark?) {
        if (mark != null && s.library == track && s.lyrics == true && send.observed(s.lyricsOffsetMs ?: 0, mark)) sync()
    }

    fun replaced(track: Long) {
        run(send.replaced(track))
        if (track == this.track) hold(null)
    }

    override fun entry(adjust: Boolean) = entered(adjust)

    override fun end() = end(phone != null || up())

    fun end(sessionUp: Boolean) {
        synchronized(this) {
            if (ended) return
            ended = true
        }
        run(send.close(sessionUp))
        if (phone != null) return ui(closed)
        hold(null)
        control.lyricsOffsetEdit(null)
        ui(closed)
    }

    companion object {
        const val GROUP = "lyricsOffset"
    }
}
