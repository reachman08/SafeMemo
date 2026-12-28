package com.jihoon.safememo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSecurityTest {

    @Test
    fun manifestUrl_isExactAllowedUrl() {
        assertEquals(
            "https://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/update.json",
            UpdateSecurity.MANIFEST_URL
        )
        assertTrue(UpdateSecurity.isAllowedManifestUrl(UpdateSecurity.MANIFEST_URL))
    }

    @Test
    fun manifestUrl_rejectsEverythingElse() {
        assertFalse(UpdateSecurity.isAllowedManifestUrl(null))
        assertFalse(UpdateSecurity.isAllowedManifestUrl(""))
        assertFalse(UpdateSecurity.isAllowedManifestUrl("http://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/update.json"))
        assertFalse(UpdateSecurity.isAllowedManifestUrl("https://raw.githubusercontent.com/reachman08/OtherRepo/main/releases/update.json"))
        assertFalse(UpdateSecurity.isAllowedManifestUrl("https://evil.com/reachman08/SafeMemo/main/releases/update.json"))
        assertFalse(UpdateSecurity.isAllowedManifestUrl("https://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/update.json?x=1"))
        assertFalse(UpdateSecurity.isAllowedManifestUrl("https://raw.githubusercontent.com.evil.com/reachman08/SafeMemo/main/releases/update.json"))
    }

    @Test
    fun apkUrl_allowsGithubAndRawGithubUnderRepo() {
        assertTrue(UpdateSecurity.isAllowedApkUrl("https://github.com/reachman08/SafeMemo/raw/main/releases/SafeMemo-v1.0.0.apk"))
        assertTrue(UpdateSecurity.isAllowedApkUrl("https://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/SafeMemo-v1.0.0.apk"))
        assertTrue(UpdateSecurity.isAllowedApkUrl("https://github.com/reachman08/SafeMemo/releases/download/v1.0.0/SafeMemo.apk"))
    }

    @Test
    fun apkUrl_rejectsNonHttps() {
        assertFalse(UpdateSecurity.isAllowedApkUrl("http://github.com/reachman08/SafeMemo/raw/main/releases/SafeMemo-v1.0.0.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("ftp://github.com/reachman08/SafeMemo/raw/main/releases/a.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("javascript:alert(1)//github.com/reachman08/SafeMemo/"))
    }

    @Test
    fun apkUrl_rejectsOtherHosts() {
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://evil.com/reachman08/SafeMemo/raw/main/releases/SafeMemo.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://github.com.evil.com/reachman08/SafeMemo/raw/main/releases/SafeMemo.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://evilgithub.com/reachman08/SafeMemo/raw/main/releases/SafeMemo.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://raw.githubusercontent.com.evil.com/reachman08/SafeMemo/x.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://objects.githubusercontent.com/reachman08/SafeMemo/x.apk"))
    }

    @Test
    fun apkUrl_rejectsOtherReposOrPathTricks() {
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://github.com/reachman08/Dynamic-Android/raw/main/releases/DynamicAndroid-app-debug.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://github.com/reachman08/SafeMemo-evil/raw/main/releases/a.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://github.com/reachman08/SafeMemo/../OtherRepo/a.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://github.com/reachman08/SafeMemo"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://github.com/otheruser/SafeMemo/raw/main/releases/a.apk"))
    }

    @Test
    fun apkUrl_rejectsUserInfoAndCustomPorts() {
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://github.com@evil.com/reachman08/SafeMemo/raw/main/releases/a.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://user:pass@github.com/reachman08/SafeMemo/raw/main/releases/a.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl("https://github.com:8443/reachman08/SafeMemo/raw/main/releases/a.apk"))
        assertFalse(UpdateSecurity.isAllowedApkUrl(null))
        assertFalse(UpdateSecurity.isAllowedApkUrl("not a url"))
    }

    @Test
    fun apkUrl_allowsExplicit443() {
        assertTrue(UpdateSecurity.isAllowedApkUrl("https://github.com:443/reachman08/SafeMemo/raw/main/releases/a.apk"))
    }

    @Test
    fun finalRedirectUrl_onlyAllowedHostsOverHttps() {
        assertTrue(UpdateSecurity.isAllowedFinalUrl("https://github.com/reachman08/SafeMemo/raw/main/releases/SafeMemo-v1.0.0.apk"))
        assertTrue(UpdateSecurity.isAllowedFinalUrl("https://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/SafeMemo-v1.0.0.apk"))
        assertTrue(UpdateSecurity.isAllowedFinalUrl("https://objects.githubusercontent.com/github-production-release-asset-2e65be/x"))
        assertFalse(UpdateSecurity.isAllowedFinalUrl("http://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/a.apk"))
        assertFalse(UpdateSecurity.isAllowedFinalUrl("https://evil.com/a.apk"))
        assertFalse(UpdateSecurity.isAllowedFinalUrl(null))
    }

    // ---------- v1.4.7: GitHub 아이콘 목록 주소 ----------

    @Test
    fun iconsUrl_isExactAllowedUrl() {
        assertEquals(
            "https://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/icons.json",
            UpdateSecurity.ICONS_URL
        )
        assertTrue(UpdateSecurity.isAllowedIconsUrl(UpdateSecurity.ICONS_URL))
    }

    @Test
    fun iconsUrl_rejectsEverythingElse() {
        assertFalse(UpdateSecurity.isAllowedIconsUrl(null))
        assertFalse(UpdateSecurity.isAllowedIconsUrl(""))
        assertFalse(UpdateSecurity.isAllowedIconsUrl("http://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/icons.json"))
        assertFalse(UpdateSecurity.isAllowedIconsUrl("https://raw.githubusercontent.com/reachman08/OtherRepo/main/releases/icons.json"))
        assertFalse(UpdateSecurity.isAllowedIconsUrl("https://evil.com/reachman08/SafeMemo/main/releases/icons.json"))
        assertFalse(UpdateSecurity.isAllowedIconsUrl("https://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/icons.json?x=1"))
        assertFalse(UpdateSecurity.isAllowedIconsUrl("https://raw.githubusercontent.com/reachman08/SafeMemo/main/releases/update.json"))
        assertFalse(UpdateSecurity.isAllowedIconsUrl("https://raw.githubusercontent.com.evil.com/reachman08/SafeMemo/main/releases/icons.json"))
    }

    // ---------- v1.4.2: 인앱 업데이트 버전 비교 ----------

    @Test
    fun isNewerVersion_latestCodeMustBeStrictlyGreater() {
        // v1.4.1(versionCode 6) → v1.4.2(versionCode 7) 업데이트가 새 버전으로 인식된다
        assertTrue(UpdateSecurity.isNewerVersion(6, 7))
        assertTrue(UpdateSecurity.isNewerVersion(5, 7))
        assertTrue(UpdateSecurity.isNewerVersion(0, 1))
        // 같은 버전·더 오래된 버전은 새 업데이트가 아니다
        assertFalse(UpdateSecurity.isNewerVersion(7, 7))
        assertFalse(UpdateSecurity.isNewerVersion(7, 6))
        assertFalse(UpdateSecurity.isNewerVersion(1, 0))
        assertFalse(UpdateSecurity.isNewerVersion(0, 0))
    }
}
