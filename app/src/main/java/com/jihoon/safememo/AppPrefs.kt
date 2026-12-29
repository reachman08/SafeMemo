package com.jihoon.safememo

import android.content.Context
import com.jihoon.safememo.core.PinKeypad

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

    /**
     * v1.2.0: 저장된 앱 기본 PIN 의 형식 — PinKeypad.FORMAT_FOUR_DIGITS / FORMAT_LONG / FORMAT_UNKNOWN.
     * v1.1.0 에서 만든 PIN 은 FORMAT_UNKNOWN 이라 숫자 키패드와 함께 '긴 암호/입력' 링크를 보여 준다.
     */
    var pinFormat: Int
        get() = sp.getInt(KEY_PIN_FORMAT, PinKeypad.FORMAT_UNKNOWN)
        set(value) {
            sp.edit().putInt(KEY_PIN_FORMAT, value).apply()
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

    /**
     * v1.1.0: 앱 시작 시 전체 잠금. 기본값 false → 업데이트 직후 일반 메모는 바로 열린다.
     * 켜면 예전처럼 앱을 열 때마다 PIN/지문으로 먼저 잠금을 푼다.
     */
    var appLockEnabled: Boolean
        get() = sp.getBoolean(KEY_APP_LOCK, false)
        set(value) {
            sp.edit().putBoolean(KEY_APP_LOCK, value).apply()
        }

    /** 잠긴 메모를 열 때 지문·얼굴 확인 창을 자동으로 띄울지 (기본 true) */
    var autoBiometricLockedMemo: Boolean
        get() = sp.getBoolean(KEY_AUTO_BIO_LOCKED, true)
        set(value) {
            sp.edit().putBoolean(KEY_AUTO_BIO_LOCKED, value).apply()
        }

    /**
     * v1.4.2: 스크린샷 허용. 기본값 true → 일반 목록·메모·설정 화면은 스크린샷 가능,
     * PIN 키패드·잠긴/비밀 메모 화면은 계속 FLAG_SECURE 로 보호한다.
     * false 로 끄면 예전처럼 모든 화면에서 스크린샷을 차단한다.
     */
    var allowScreenshots: Boolean
        get() = sp.getBoolean(KEY_ALLOW_SCREENSHOTS, true)
        set(value) {
            sp.edit().putBoolean(KEY_ALLOW_SCREENSHOTS, value).apply()
        }

    /**
     * v1.4.7: GitHub 에서 마지막으로 내려받은 제목 옆 아이콘 목록(releases/icons.json 원문).
     * 이모지 글자 목록일 뿐 메모·사진·PIN 같은 사용자 비밀 정보는 전혀 들어가지 않는다.
     * 사용자가 직접 누를 때만 새로 받고, 없거나 망가졌으면 내장 아이콘만 쓴다.
     */
    var remoteIconsJson: String?
        get() = sp.getString(KEY_REMOTE_ICONS, null)
        set(value) {
            sp.edit().putString(KEY_REMOTE_ICONS, value).apply()
        }

    /**
     * v1.5.0: 언어를 바꾸면 메모 제목·본문을 온디바이스(오프라인)로 번역해서 보여 줄지.
     * 사용자가 언어 전환 시 번역을 명시적으로 골랐으므로 기본값은 true.
     * 잠긴·비밀 메모는 이 값과 상관없이 절대 번역하지 않고, 원본은 항상 그대로 보관된다.
     */
    var autoTranslate: Boolean
        get() = sp.getBoolean(KEY_AUTO_TRANSLATE, true)
        set(value) {
            sp.edit().putBoolean(KEY_AUTO_TRANSLATE, value).apply()
        }

    /**
     * v1.5.6: 목록 순서 잠금(드래그 이동 잠금). 기본값 true — 업데이트 직후 스크롤하다 메모 순서가
     * 실수로 바뀌지 않게 보호한다. 끄면 ⠿ 손잡이 드래그 · 길게 눌러 끌기로 순서를 옮길 수 있다.
     * 길게 눌러 여러 개 선택하는 기능은 잠금과 상관없이 항상 그대로 동작한다.
     * 이 설정은 순서 데이터(vault/memo_order.enc)를 전혀 건드리지 않는다.
     */
    var dragReorderLocked: Boolean
        get() = sp.getBoolean(KEY_DRAG_REORDER_LOCKED, true)
        set(value) {
            sp.edit().putBoolean(KEY_DRAG_REORDER_LOCKED, value).apply()
        }

    companion object {
        const val PREF_FILE = "safememo_prefs"
        const val KEY_PIN = "pin_hash"
        const val KEY_PIN_FORMAT = "pin_format"
        const val KEY_BIO = "biometric_enabled"
        const val KEY_DARK = "dark_theme"
        const val KEY_LANG = "app_language"
        const val DEFAULT_LANG = "ko"
        const val KEY_APP_LOCK = "app_lock_enabled"
        const val KEY_AUTO_BIO_LOCKED = "auto_biometric_locked_memo"
        const val KEY_ALLOW_SCREENSHOTS = "allow_screenshots"
        const val KEY_REMOTE_ICONS = "remote_icons_json"
        const val KEY_AUTO_TRANSLATE = "auto_translate_on_language_switch"
        const val KEY_DRAG_REORDER_LOCKED = "drag_reorder_locked"
    }
}
