package com.omnilab.touch.update

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Zero-dependency read-only ContentProvider that exposes only the single downloaded
 * in-app update APK to Android's system PackageInstaller (API 24+ FileUriExposedException safe).
 */
class ApkFileProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.omnilab.touch.apkprovider"
        const val UPDATE_DIR_NAME = "updates"
        const val UPDATE_APK_NAME = "OMNI-TOUCH_MkII_update.apk"

        fun getUpdateApkFile(context: Context): File {
            val dir = File(context.cacheDir, UPDATE_DIR_NAME)
            if (!dir.exists()) dir.mkdirs()
            return File(dir, UPDATE_APK_NAME)
        }

        fun getUpdateApkUri(): Uri =
            Uri.parse("content://$AUTHORITY/$UPDATE_APK_NAME")
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val ctx = context ?: return null
        val file = getUpdateApkFile(ctx)
        if (!file.exists()) return null

        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { idx ->
            when (cols[idx]) {
                OpenableColumns.DISPLAY_NAME -> UPDATE_APK_NAME
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException("Missing context")
        val file = getUpdateApkFile(ctx)
        if (!file.exists()) {
            throw FileNotFoundException("Update APK not found")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
