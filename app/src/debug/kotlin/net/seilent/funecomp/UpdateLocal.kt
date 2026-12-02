package net.seilent.funecomp

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.util.Log
import net.seilent.funekit.artist.Http
import net.seilent.funekit.artist.Response
import net.seilent.funekit.artist.UrlHttp

class UpdateLocal : ContentProvider() {
    override fun onCreate(): Boolean {
        val c = context ?: return false
        base(c)?.let { b ->
            Updates.init(c, Local(b))
            Log.w(Remote.TAG, "update list $b")
        }
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    class Local(private val base: String) : Http {
        private val http = UrlHttp(timeoutMs = 30_000)

        private fun local(url: String) = "$base/${Uri.parse(url).lastPathSegment.orEmpty()}"

        override fun get(url: String, headers: Map<String, String>): Response = http.get(local(url), headers)

        override fun download(url: String, headers: Map<String, String>, sink: (Int, ByteArray, Int) -> Boolean): Response = http.download(local(url), headers, sink)
    }

    companion object {
        const val PREFS = "updlocal"
        const val BASE = "base"

        fun base(c: Context): String? = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(BASE, null)?.trim()?.removeSuffix("/")?.takeIf { it.isNotEmpty() }
    }
}
