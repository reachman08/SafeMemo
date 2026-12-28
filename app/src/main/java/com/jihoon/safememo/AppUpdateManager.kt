package com.jihoon.safememo

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.jihoon.safememo.core.RemoteIcons
import com.jihoon.safememo.core.UpdateSecurity
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * GitHub 릴리스 기반 수동 인앱 업데이트 (reachman08/SafeMemo).
 *
 * - 설정 화면에서 사용자가 "GitHub 업데이트 확인"을 직접 눌렀을 때만 네트워크를 사용한다.
 *   (앱 시작 시 자동 확인 없음, 광고/분석/추적 없음)
 * - update.json 은 오직 https://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/update.json
 *   에서만 가져온다. (UpdateSecurity.isAllowedManifestUrl)
 * - APK 다운로드 주소는 https + github.com 또는 raw.githubusercontent.com + /reachman08/SafeMemo/ 경로만
 *   허용하고, 리다이렉트를 따라간 최종 호스트도 허용 목록으로 검사한다.
 * - 다운로드한 APK는 cacheDir/apk/update.apk 로 저장하고, update.json에 sha256이 있으면 검증한다.
 * - 설치 화면은 자체 FileProvider(content://<pkg>.fileprovider/apk/update.apk)로 넘긴다.
 */
data class UpdateInfo(
    val latestVersionCode: Int,
    val latestVersionName: String,
    val apkUrl: String,
    val sha256: String,
    val releasedAt: String,
    val notesKo: String,
    val notesEn: String,
    val notesJa: String
) {
    /** lang: "ko" | "en" | "ja" (그 외는 en → ko 순서로 대체) */
    fun notes(lang: String): String = when (lang) {
        "ko" -> notesKo
        "ja" -> notesJa
        "en" -> notesEn
        else -> notesEn
    }.ifBlank { notesEn.ifBlank { notesJa.ifBlank { notesKo } } }
}

object AppUpdateManager {
    const val UPDATE_URL = UpdateSecurity.MANIFEST_URL
    private const val MAX_JSON_BYTES = 128 * 1024
    // v1.5.1: v1.5.0 APK 가 72.8MB(ML Kit 번역 네이티브 라이브러리)라 여유를 두고 120MiB 로 올린다
    private const val MAX_APK_BYTES = 120L * 1024 * 1024
    private const val USER_AGENT = "SecretMemo/1.0.0"

    fun currentVersionCode(context: Context): Int = try {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        @Suppress("DEPRECATION")
        pi.longVersionCode.toInt()
    } catch (_: Throwable) {
        0
    }

    fun currentVersionName(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0"
    } catch (_: Throwable) {
        "1.0.0"
    }

    fun parse(json: String): UpdateInfo? {
        return try {
            val o = JSONObject(json)
            val code = o.optInt("latestVersionCode", 0)
            val name = o.optString("latestVersionName", "").trim()
            if (code <= 0 || name.isEmpty()) return null
            val apkUrl = o.optString("apkUrl", "").trim()
            if (!UpdateSecurity.isAllowedApkUrl(apkUrl)) return null
            val sha = o.optString("sha256", "").trim().lowercase()
            UpdateInfo(
                latestVersionCode = code,
                latestVersionName = name.take(24),
                apkUrl = apkUrl,
                sha256 = if (sha.length == 64 && sha.all { it in "0123456789abcdef" }) sha else "",
                releasedAt = o.optString("releasedAt", "").trim().take(40),
                notesKo = o.optString("notes_ko", "").trim().take(1200),
                notesEn = o.optString("notes_en", "").trim().take(1200),
                notesJa = o.optString("notes_ja", "").trim().take(1200)
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun isNewer(context: Context, info: UpdateInfo): Boolean =
        info.latestVersionCode > currentVersionCode(context)

    /** update.json 확인. 콜백은 메인 스레드로 전달된다. */
    fun check(callback: (UpdateInfo?, String?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        Thread {
            var info: UpdateInfo? = null
            var err: String? = null
            var conn: HttpURLConnection? = null
            try {
                if (!UpdateSecurity.isAllowedManifestUrl(UPDATE_URL)) {
                    err = "insecure url"
                } else {
                    conn = (URL(UPDATE_URL).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 8000
                        readTimeout = 8000
                        instanceFollowRedirects = true
                        setRequestProperty("Accept", "application/json")
                        setRequestProperty("User-Agent", USER_AGENT)
                    }
                    val code = conn.responseCode
                    if (code != 200) {
                        err = "HTTP $code"
                    } else if (!UpdateSecurity.isAllowedFinalUrl(conn.url?.toString())) {
                        err = "unexpected redirect"
                    } else {
                        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                            val buf = CharArray(8192)
                            val sb = StringBuilder()
                            while (true) {
                                val n = reader.read(buf)
                                if (n <= 0) break
                                sb.append(buf, 0, n)
                                if (sb.length > MAX_JSON_BYTES) break
                            }
                            sb.toString()
                        }
                        if (text.length > MAX_JSON_BYTES) {
                            err = "too large"
                        } else {
                            val parsed = parse(text)
                            if (parsed == null) err = "parse error / disallowed apk url" else info = parsed
                        }
                    }
                }
            } catch (e: Exception) {
                err = e.javaClass.simpleName
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
            }
            main.post { callback(info, err) }
        }.start()
    }

    /**
     * v1.4.7: GitHub 의 제목 옆 아이콘 목록(releases/icons.json)을 내려받는다.
     * 사용자가 설정의 'GitHub 업데이트 확인' 이나 아이콘 선택 창의 '↻' 를 직접 눌렀을 때만 호출한다.
     * 보내는 것은 GET 요청뿐이며 메모·사진·PIN 등 어떤 사용자 데이터도 전송하지 않는다.
     * 콜백은 메인 스레드로 전달된다: (정리된 원격 아이콘 목록, 오류 메시지).
     */
    fun fetchIcons(callback: (List<String>?, String?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        Thread {
            var icons: List<String>? = null
            var err: String? = null
            var conn: HttpURLConnection? = null
            try {
                val url = UpdateSecurity.ICONS_URL
                if (!UpdateSecurity.isAllowedIconsUrl(url)) {
                    err = "insecure url"
                } else {
                    conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 8000
                        readTimeout = 8000
                        instanceFollowRedirects = true
                        setRequestProperty("Accept", "application/json")
                        setRequestProperty("User-Agent", USER_AGENT)
                    }
                    val code = conn.responseCode
                    if (code != 200) {
                        err = "HTTP $code"
                    } else if (!UpdateSecurity.isAllowedFinalUrl(conn.url?.toString())) {
                        err = "unexpected redirect"
                    } else {
                        val sb = StringBuilder()
                        conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                            val buf = CharArray(4096)
                            while (true) {
                                val n = reader.read(buf)
                                if (n <= 0) break
                                sb.append(buf, 0, n)
                                if (sb.length > RemoteIcons.MAX_JSON_CHARS) break
                            }
                        }
                        val parsed = RemoteIcons.parse(sb.toString())
                        if (parsed == null) err = "parse error" else icons = parsed
                    }
                }
            } catch (e: Exception) {
                err = e.javaClass.simpleName
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
            }
            main.post { callback(icons, err) }
        }.start()
    }

    fun apkDir(context: Context): File = File(context.applicationContext.cacheDir, "apk").apply { mkdirs() }

    fun apkFile(context: Context): File = File(apkDir(context), "update.apk")

    fun sha256(file: File): String {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            ""
        }
    }

    /** APK 다운로드 + 호스트 검증 + SHA-256 검증. 콜백은 메인 스레드로 전달된다. */
    fun download(
        context: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit,
        onDone: (File?, String?) -> Unit
    ) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        if (!UpdateSecurity.isAllowedApkUrl(info.apkUrl)) {
            main.post { onDone(null, "insecure url") }
            return
        }
        Thread {
            var out: File? = null
            var err: String? = null
            var conn: HttpURLConnection? = null
            var fos: FileOutputStream? = null
            try {
                val dir = apkDir(app)
                val tmp = File(dir, "update.apk.part")
                val target = File(dir, "update.apk")
                if (tmp.exists()) tmp.delete()
                conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 20000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                val code = conn.responseCode
                if (code != 200) {
                    err = "HTTP $code"
                } else {
                    val finalUrl = conn.url?.toString()
                    if (!UpdateSecurity.isAllowedFinalUrl(finalUrl)) {
                        err = "disallowed redirect host"
                    } else {
                        val total = conn.contentLengthLong
                        if (total > MAX_APK_BYTES) {
                            err = "too large"
                        } else {
                            fos = FileOutputStream(tmp)
                            conn.inputStream.use { input ->
                                val buf = ByteArray(64 * 1024)
                                var written = 0L
                                var lastPct = -1
                                while (true) {
                                    val n = input.read(buf)
                                    if (n <= 0) break
                                    written += n
                                    if (written > MAX_APK_BYTES) throw IllegalStateException("too large")
                                    fos.write(buf, 0, n)
                                    if (total > 0) {
                                        val pct = ((written * 100) / total).toInt().coerceIn(0, 100)
                                        if (pct != lastPct) {
                                            lastPct = pct
                                            main.post { onProgress(pct) }
                                        }
                                    }
                                }
                            }
                            fos.flush()
                            fos.close()
                            fos = null
                            val size = tmp.length()
                            if (size < 100_000L) {
                                err = "download incomplete"
                            } else if (info.sha256.length == 64) {
                                val got = sha256(tmp)
                                if (!got.equals(info.sha256, ignoreCase = true)) {
                                    err = "checksum mismatch"
                                }
                            }
                            if (err == null) {
                                if (target.exists()) target.delete()
                                if (!tmp.renameTo(target)) {
                                    tmp.copyTo(target, overwrite = true)
                                    tmp.delete()
                                }
                                out = target
                            } else {
                                tmp.delete()
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                err = e.javaClass.simpleName
            } finally {
                try {
                    fos?.close()
                } catch (_: Throwable) {
                }
                try {
                    conn?.disconnect()
                } catch (_: Throwable) {
                }
            }
            main.post { onDone(out, err) }
        }.start()
    }

    fun canInstallPackages(context: Context): Boolean = try {
        context.packageManager.canRequestPackageInstalls()
    } catch (_: Throwable) {
        false
    }

    /** "알 수 없는 앱 설치" 설정 화면으로 이동 */
    fun openInstallPermissionSettings(context: Context) {
        try {
            val i = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        } catch (_: Throwable) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * 다운로드한 APK를 자체 FileProvider(content://<pkg>.fileprovider/apk/update.apk)로
     * 시스템 설치기에 전달한다.
     */
    fun install(context: Context, file: File): Boolean {
        if (!file.exists()) return false
        if (!canInstallPackages(context)) {
            openInstallPermissionSettings(context)
            return false
        }
        return try {
            val uri = Uri.parse("content://${context.packageName}.fileprovider/apk/${file.name}")
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                clipData = ClipData.newRawUri("apk", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
