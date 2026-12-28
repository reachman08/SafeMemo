package com.jihoon.safememo

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * 앱 내 언어 선택을 안드로이드 13+ 의 앱별 언어(LocaleManager)와
 * 모든 기기에서 확실히 동작하는 Configuration 래핑 둘 다로 적용한다.
 *
 * - 저장값: "system" | "ko" | "en" | "ja" (SharedPreferences)
 * - "system" 이면 휴대폰 시스템 언어를 그대로 따른다.
 * - 그 외에는 attachBaseContext 에서 리소스 Configuration 의 로케일을 바꿔
 *   앱 전체(문자열 리소스 4개 언어)가 즉시 그 언어로 표시되게 한다.
 */
object LocaleHelper {
    val TAGS = listOf("system", "ko", "en", "ja")

    fun isSupported(tag: String): Boolean = tag in TAGS

    fun wrap(base: Context, lang: String): Context {
        if (lang == "system" || !isSupported(lang)) return base
        val locale = Locale.forLanguageTag(lang)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    fun displayName(context: Context, lang: String): String = when (lang) {
        "ko" -> context.getString(R.string.lang_ko)
        "en" -> context.getString(R.string.lang_en)
        "ja" -> context.getString(R.string.lang_ja)
        else -> context.getString(R.string.lang_system)
    }
}
