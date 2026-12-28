package com.jihoon.safememo.core

import java.net.URI

/**
 * GitHub 자가 업데이트용 주소 검증 (순수 Kotlin → JVM 단위 테스트 가능).
 *
 * - 업데이트 정보(update.json)는 오직 이 고정 HTTPS 주소에서만 가져온다.
 * - APK 다운로드 주소는 반드시 https 이고, host 가 github.com 또는 raw.githubusercontent.com 이며,
 *   경로가 /reachman08/SafeMemo/ 아래여야 한다. (다른 저장소/다른 호스트로의 전환 차단)
 * - 리다이렉트를 따라간 뒤 최종 호스트도 허용 목록(github.com, raw.githubusercontent.com,
 *   objects.githubusercontent.com) 안이어야 한다.
 */
object UpdateSecurity {
    const val OWNER_REPO = "/reachman08/SafeMemo/"
    const val MANIFEST_URL =
        "https://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/update.json"
    /** v1.4.7: 제목 옆 아이콘 목록 — GitHub 에서 손으로 열 때만 가져오는 고정 HTTPS 주소 */
    const val ICONS_URL =
        "https://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/icons.json"

    private val ALLOWED_APK_HOSTS = setOf("github.com", "raw.githubusercontent.com")
    private val ALLOWED_REDIRECT_HOSTS = setOf("github.com", "raw.githubusercontent.com", "objects.githubusercontent.com")

    /**
     * 인앱 업데이트 비교: 설치된 versionCode 보다 latestVersionCode 가 클 때만 새 버전 (예: 7 > 6 → true, 6 > 6 → false).
     * v1.4.2: 비교 규칙을 순수 함수로 분리해 단위 테스트로 고정한다.
     */
    fun isNewerVersion(installedVersionCode: Int, latestVersionCode: Int): Boolean =
        latestVersionCode > installedVersionCode

    fun isAllowedManifestUrl(url: String?): Boolean {
        if (url != MANIFEST_URL) return false
        val uri = parse(url) ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host == "raw.githubusercontent.com" &&
            uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443) &&
            uri.path == "/reachman08/SafeMemo/main/releases/update.json"
    }

    /** v1.4.7: 아이콘 목록 주소는 update.json 과 같은 저장소·같은 고정 경로만 허용한다 */
    fun isAllowedIconsUrl(url: String?): Boolean {
        if (url != ICONS_URL) return false
        val uri = parse(url) ?: return false
        return uri.scheme.equals("https", ignoreCase = true) &&
            uri.host == "raw.githubusercontent.com" &&
            uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443) &&
            uri.path == "/reachman08/SafeMemo/main/releases/icons.json"
    }

    fun isAllowedApkUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = parse(url) ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase() ?: return false
        if (host !in ALLOWED_APK_HOSTS) return false
        val path = uri.path ?: return false
        if (!path.startsWith(OWNER_REPO)) return false
        if (path.contains("..")) return false
        if (path.contains('\\')) return false
        return true
    }

    /** 리다이렉트 후 최종 연결 주소가 허용 호스트인지 검사 */
    fun isAllowedFinalUrl(url: String?): Boolean {
        val uri = parse(url ?: return false) ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        return host in ALLOWED_REDIRECT_HOSTS
    }

    private fun parse(url: String): URI? = try {
        val uri = URI(url.trim())
        if (uri.host == null) null else uri
    } catch (_: Throwable) {
        null
    }
}
