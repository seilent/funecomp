package net.seilent.funecomp.drive

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import net.seilent.funekit.drive.Entry

class DriveEntry : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = Entry.call(checkNotNull(context), method, arg, extras)

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = throw UnsupportedOperationException("query")

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("insert")

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("update")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("delete")

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = throw UnsupportedOperationException("openFile")

    override fun getType(uri: Uri): String? = null
}
