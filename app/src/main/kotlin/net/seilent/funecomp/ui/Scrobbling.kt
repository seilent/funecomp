package net.seilent.funecomp.ui

import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import net.seilent.funecomp.state.DeviceState
import net.seilent.funekit.artist.Accounts
import net.seilent.funekit.artist.AppPair

private const val SIGN_OUT = "sign out"
private const val KEEP_SIGNED_IN = "keep signed in"
private const val REVOKE_INFO = "revoke access on last.fm"
const val SCROBBLE_KEY = "scrobble"

@Immutable
data class ScrobbleView(
    val accounts: Accounts = Accounts(),
    val queued: Int = 0,
    val lastFm: String = "",
    val listenBrainz: String = "",
    val app: AppPair = AppPair.EMPTY,
    val pending: Boolean = false,
    val keyRefused: Set<String> = emptySet(),
    val tokenPage: String = "",
) {
    val signedIn: Boolean get() = accounts.lastFmSession.isNotBlank() && accounts.pair(app) != null

    val lastFmRow: String
        get() = when {
            signedIn && Accounts.LAST_FM in keyRefused -> if (accounts.own) "api key refused" else "app key refused"
            signedIn -> accounts.lastFmUser
            app.empty -> "not in this build"
            pending -> lastFm.ifEmpty { "waiting" }
            else -> lastFm.ifEmpty { "not signed in" }
        }
}

internal class ScrobItem(val title: String, val value: String, val tag: String, val info: Boolean = false, val label: Boolean = false, val tap: (Int) -> Unit = {})

internal fun scrobbleItems(device: DeviceState, view: ScrobbleView, labels: Boolean, taps: (String) -> (Int) -> Unit = { { _ -> } }): List<ScrobItem> = buildList {
    val row = device.schema.rows.firstOrNull { it.key == SCROBBLE_KEY }.takeIf { device.hello != null }
    val a = view.accounts
    if (row != null) {
        if (labels) add(ScrobItem("dap", "", "label.dap", label = true))
        add(ScrobItem(row.label ?: SCROBBLE_KEY, row.display(device.settings.values[SCROBBLE_KEY]), "dap", tap = taps("dap")))
    }
    if (labels) add(ScrobItem("last.fm", "", "label.lastfm", label = true))
    add(ScrobItem("last.fm", if (a.lastFm) ON else OFF, "lastfm", tap = taps("lastfm")))
    add(ScrobItem("user", view.lastFmRow, "account", tap = taps("account")))
    if (labels) add(ScrobItem("listenbrainz", "", "label.listenbrainz", label = true))
    add(ScrobItem("listenbrainz", if (a.listenBrainz) ON else OFF, "listenbrainz", tap = taps("listenbrainz")))
    add(ScrobItem("get token", view.tokenPage, "gettoken", tap = taps("gettoken")))
    add(ScrobItem("token", view.listenBrainz.ifEmpty { a.listenBrainzUser.takeIf { a.token.isNotBlank() } ?: "not set" }, "token", tap = taps("token")))
    add(ScrobItem("queued", view.queued.toString(), "queued", info = true))
}

internal fun scrobbleRows(items: List<ScrobItem>, st: OwnState): List<OwnRow> = items.mapIndexed { i, l -> if (l.label) OwnRow.Label(l.title) else OwnRow.Setting(l.title, l.value, focused = i == st.focus, info = l.info) }

@Composable
fun ScrobbleRows(ctx: Ctx, view: ScrobbleView, labels: Boolean = true) {
    val ui = LocalUi.current
    val row = ctx.device.schema.rows.firstOrNull { it.key == SCROBBLE_KEY }.takeIf { ctx.device.hello != null }
    var focus by rememberSaveable { mutableStateOf(if (row != null) "dap" else "lastfm") }
    val a = view.accounts
    fun signOut(service: String, keep: Keep) = ctx.sheet.open("$SIGN_OUT?", listOf(SIGN_OUT, KEEP_SIGNED_IN), 1, keep = keep) { if (it == 0) ctx.control.signOut(service) }
    fun entry(title: String, start: String, secret: Boolean, keep: Keep, done: (String) -> Unit) = ctx.sheet.openEntry(title, keep = keep) {
        key(title) {
            TextEntry(start, secret = secret) { t ->
                ctx.sheet.close()
                done(t.trim())
            }
        }
    }
    val list = rememberLazyListState()
    fun keep(i: Int) = Keep(list, i, ui.px(ui.contentTop))
    val live by rememberUpdatedState(ctx.device)
    val sheet = remember { Any() }
    LaunchedEffect(row) { if (row == null) ctx.sheet.closeIf(sheet) }
    val taps: (String) -> (Int) -> Unit = { tag ->
        when (tag) {
            "dap" -> { i ->
                val r0 = row
                if (r0 != null) {
                    val sel = r0.selector(live.settings.values[SCROBBLE_KEY], 0)
                    ctx.sheet.open((r0.label ?: SCROBBLE_KEY).lowercase(), sel.items, sel.focus, sel.info, owner = sheet, keep = keep(i)) { k ->
                        val r = live.schema.rows.firstOrNull { it.key == SCROBBLE_KEY }.takeIf { live.hello != null } ?: return@open
                        (r.picked(k, live.settings.values[SCROBBLE_KEY], 0) as? Send.Set)?.let {
                            ctx.control.set(it.key, it.value) { code -> r.refused(code)?.let { f -> ctx.toast.show(f.field, f.range) } }
                        }
                    }
                }
            }
            "lastfm" -> { i -> onOffSheet(ctx, "last.fm", a.lastFm, keep(i)) { ctx.control.scrobble(a.copy(lastFm = it)) } }
            "account" -> { i ->
                if (view.signedIn) {
                    ctx.sheet.open(a.lastFmUser, listOf(SIGN_OUT), info = listOf(REVOKE_INFO), keep = keep(i), titleMixed = true) { signOut(Accounts.LAST_FM, keep(i)) }
                } else {
                    ctx.control.lastFmSignIn()
                }
            }
            "listenbrainz" -> { i -> onOffSheet(ctx, "listenbrainz", a.listenBrainz, keep(i)) { ctx.control.scrobble(a.copy(listenBrainz = it)) } }
            "gettoken" -> { _ -> ctx.control.openListenBrainzToken() }
            "token" -> { i ->
                fun change(k: Keep) = entry("listenbrainz token", a.token, true, k) { if (it.isNotEmpty()) ctx.control.listenBrainzToken(it) }
                if (a.token.isNotBlank()) {
                    ctx.sheet.open(a.listenBrainzUser.ifBlank { "listenbrainz" }, listOf("change token", SIGN_OUT), keep = keep(i), titleMixed = a.listenBrainzUser.isNotBlank()) { if (it == 0) change(keep(i)) else signOut(Accounts.LISTEN_BRAINZ, keep(i)) }
                } else {
                    change(keep(i))
                }
            }
            else -> { _ -> }
        }
    }
    val items = scrobbleItems(ctx.device, view, labels, taps)
    val at = items.indexOfFirst { it.tag == focus }.coerceAtLeast(0)
    val own = LocalOwn.current
    SideEffect { own.focus = at }
    OwnList(list)
    Rows(ui.contentTop, list) {
        itemsIndexed(items, key = { _, l -> l.tag }) { i, l ->
            if (l.label) {
                SectionLabel(l.title)
            } else {
                SettingsRow(l.title, l.value, Modifier.enter().testTag("scrobble.${l.tag}"), focused = at == i, info = l.info) {
                    if (!l.info) {
                        own.focus = i
                        focus = l.tag
                        l.tap(i)
                    }
                }
            }
        }
    }
}
