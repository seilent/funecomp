package net.seilent.funecomp

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.util.Log
import net.seilent.funecomp.sources.LrcRed
import net.seilent.funecomp.sources.LyricsPlus
import net.seilent.funecomp.sources.NetEase
import net.seilent.funecomp.sources.Unison
import net.seilent.funekit.artist.Lrclib
import net.seilent.funekit.artist.UrlHttp
import java.net.URI

class LyricSite : ContentProvider() {
    override fun onCreate(): Boolean {
        val c = context ?: return false
        val base = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(BASE, null)?.trim()?.removeSuffix("/")?.takeIf { it.isNotEmpty() } ?: return true
        if (!PlayerSite.SITE.matches(base)) {
            Log.w(Remote.TAG, "lyric site: base $base ignored")
            return true
        }
        val open = UrlHttp.open
        UrlHttp.open = { u -> open(if (u.host in HOSTS) URI("$base/${u.host}${u.rawPath}${u.rawQuery?.let { "?$it" } ?: ""}") else u) }
        Log.w(Remote.TAG, "lyric site $base")
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val PREFS = "lyrsite"
        const val BASE = "base"
        private val HOSTS = listOf(LrcRed.BASE, LyricsPlus.BASE, Unison.BASE, Lrclib.BASE, NetEase.SEARCH).mapTo(HashSet()) { URI(it).host }
    }
}
