package com.jihoon.safememo

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * 외부 라이브러리 없는 최소 FileProvider.
 *
 * res/xml/file_paths.xml 과 같은 cacheDir 하위 폴더 두 개만 노출한다:
 *  - apk/    : 인앱 GitHub 업데이트로 내려받은 APK (content://<pkg>.fileprovider/apk/update.apk)
 *  - backup/ : 암호화 백업 공유용 임시 .safememo 파일 (content://<pkg>.fileprovider/backup/<name>)
 *
 * 경로 이탈(.., 슬래시) 차단 · 읽기 전용 · exported=false + grantUriPermissions
 */
class UpdateFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun rootDir(segment: String): File? = when (segment) {
        "apk" -> context?.applicationContext?.cacheDir?.let { File(it, "apk") }
        "backup" -> context?.applicationContext?.cacheDir?.let { File(it, "backup") }
        else -> null
    }

    private fun fileFor(uri: Uri): File? {
        val segs = uri.pathSegments
        if (segs.size != 2) return null
        val root = rootDir(segs[0]) ?: return null
        val name = segs[1]
        if (name.isEmpty() || name.contains("..") || name.contains('/') || name.contains('\\')) return null
        val f = File(root, name)
        return try {
            val canon = f.canonicalPath
            val rootCanon = root.canonicalPath
            if (canon.startsWith(rootCanon + File.separator)) f else null
        } catch (_: Throwable) {
            null
        }
    }

    override fun getType(uri: Uri): String {
        val seg = uri.pathSegments.firstOrNull()
        return if (seg == "apk") "application/vnd.android.package-archive" else "application/octet-stream"
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val f = fileFor(uri) ?: throw FileNotFoundException("not allowed: $uri")
        if (!f.exists() || !f.isFile) throw FileNotFoundException("missing: $uri")
        if (mode.contains("w")) throw SecurityException("read-only provider")
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val f = fileFor(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols)
        val row = arrayOfNulls<Any>(cols.size)
        for (i in cols.indices) {
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> row[i] = f.name
                OpenableColumns.SIZE -> row[i] = f.length()
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
