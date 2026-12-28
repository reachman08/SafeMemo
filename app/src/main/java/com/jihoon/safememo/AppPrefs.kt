package com.jihoon.safememo

import android.content.Context

/**
 * 앱 환경 설정 (SharedPreferences).
 * PIN 은 해시 문자열(v1:iterations:salt:hash)만 저장하며 원문은 저장하지 않는다.
 * 메모/사진/PIN 해시가 이 파일에 들어가므로 allowBackup=false 로 백업에서 제외한다.
 */
class AppPrefs(context: Context) {
    private val sp = context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    var pinHash: String?
        get() = sp.getString(KEY_PIN, null)
        set(value) {
            sp.edit().putString(KEY_PIN, value).apply()
        }

    var biometricEnabled: Boolean
        get() = sp.getBoolean(KEY_BIO, false)
        set(value) {
            sp.edit().putBoolean(KEY_BIO, value).apply()
        }

    var darkTheme: Boolean
        get() = sp.getBoolean(KEY_DARK, true)
        set(value) {
            sp.edit().putBoolean(KEY_DARK, value).apply()
        }

    /** "system" | "ko" | "en" | "ja" — 기본값은 한국어("ko") */
    var appLanguage: String
        get() = sp.getString(KEY_LANG, DEFAULT_LANG) ?: DEFAULT_LANG
        set(value) {
            sp.edit().putString(KEY_LANG, value).apply()
        }

    companion object {
        const val PREF_FILE = "safememo_prefs"
        const val KEY_PIN = "pin_hash"
        const val KEY_BIO = "biometric_enabled"
        const val KEY_DARK = "dark_theme"
        const val KEY_LANG = "app_language"
        const val DEFAULT_LANG = "ko"
    }
}
