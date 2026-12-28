package com.jihoon.safememo

import android.content.Context
import androidx.biometric.BiometricManager

/** 지문/얼굴 인식 사용 가능 여부 (AndroidX BiometricManager) */
object BiometricHelper {
    const val ALLOWED_AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK

    fun canAuthenticate(context: Context): Boolean = try {
        BiometricManager.from(context).canAuthenticate(ALLOWED_AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
    } catch (_: Throwable) {
        false
    }
}
