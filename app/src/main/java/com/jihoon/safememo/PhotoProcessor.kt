package com.jihoon.safememo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/**
 * 사진 가공 (메모리만 사용, 파일로 저장하지 않음).
 *
 * - prepareForVault: 포토 피커에서 고른 사진을 금고에 넣기 전에
 *   긴 변 2560px 이하로 줄이고 JPEG(품질 88)로 다시 인코딩한다.
 *   다시 인코딩하면 EXIF(GPS 위치 등) 메타데이터가 제거되는 부수 효과도 있다.
 * - decodeThumb / decodeFull: 암호를 푼 사진 바이트에서 필요한 크기의 Bitmap 만 디코딩.
 */
object PhotoProcessor {
    const val MAX_DIM = 2560
    private const val JPEG_QUALITY = 88

    fun prepareForVault(original: ByteArray): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(original, 0, original.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return original

        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxSide / (sample * 2) >= MAX_DIM) sample *= 2

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = try {
            BitmapFactory.decodeByteArray(original, 0, original.size, opts)
        } catch (_: Throwable) {
            null
        } ?: return original

        return try {
            val curMax = maxOf(decoded.width, decoded.height)
            val scaled = if (curMax > MAX_DIM) {
                val scale = MAX_DIM.toFloat() / curMax
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else decoded
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
            val out = baos.toByteArray()
            if (out.isNotEmpty()) out else original
        } catch (_: Throwable) {
            try {
                decoded.recycle()
            } catch (_: Throwable) {
            }
            original
        }
    }

    fun decodeThumb(bytes: ByteArray, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxSide / (sample * 2) >= targetPx) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    fun decodeFull(bytes: ByteArray): Bitmap? = decodeThumb(bytes, MAX_DIM)
}
