package com.batteryleft.shared

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * Read-only export of files/samples.csv for adb, since release builds can't be read with run-as:
 *   adb shell content read --uri content://com.batteryleft.samples/samples.csv > samples.csv
 * Guarded by android.permission.DUMP (held by the adb shell, not grantable to normal apps).
 */
class SamplesProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val f = File(requireNotNull(context).filesDir, "samples.csv")
        if (!f.exists()) return null
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "text/csv"
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
