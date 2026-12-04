package net.seilent.funecomp

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.net.Uri
import android.util.Log
import net.seilent.funecomp.push.FwKeys
import net.seilent.funekit.artist.UrlHttp
import java.io.IOException

class PlayerSite : ContentProvider() {
    override fun onCreate(): Boolean {
        val c = context ?: return false
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val base = p.getString(BASE, null)?.trim()?.removeSuffix("/")?.takeIf { it.isNotEmpty() } ?: return true
        if (!SITE.matches(base)) {
            Log.w(Remote.TAG, "player site: base $base ignored")
            return true
        }
        val open = UrlHttp.open
        UrlHttp.open = { u -> if (u.host in LOOPBACK) open(u) else throw IOException("player site: ${u.host} refused") }
        val key = point(p, KEY)
        val feedKey = point(p, FEED_KEY)
        PlayerSeam.set(base, key?.let { FwKeys(FwKeys.POINTS + it) } ?: FwKeys.RELEASE, feedKey?.let { FwKeys(FwKeys.FEED_POINTS + it) } ?: FwKeys.FEED)
        Log.w(Remote.TAG, "player site $base key ${key != null} feed key ${feedKey != null}")
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val PREFS = "plsite"
        const val BASE = "base"
        const val KEY = "key"
        const val FEED_KEY = "feedKey"
        private val LOOPBACK = setOf("127.0.0.1", "localhost")
        private val SITE = Regex("http://(127\\.0\\.0\\.1|localhost):[0-9]{1,5}")
        private val POINT = Regex("04[0-9a-f]{128}")

        private fun point(p: SharedPreferences, k: String): String? {
            val v = p.getString(k, null)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            if (POINT.matches(v)) return v
            Log.w(Remote.TAG, "player site: $k ignored")
            return null
        }
    }
}
