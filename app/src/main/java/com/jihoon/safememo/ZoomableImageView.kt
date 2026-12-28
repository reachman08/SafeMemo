package com.jihoon.safememo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View

/**
 * 핀치 줌 + 두 번 탭 확대 + 드래그 이동이 되는 사진 뷰어.
 * Bitmap 은 메모리에서만 그리며 파일로 저장하지 않는다.
 */
class ZoomableImageView(context: Context) : View(context) {
    private var bitmap: Bitmap? = null
    private val drawMatrix = Matrix()
    private val values = FloatArray(9)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var baseScale = 1f
    private var currentScale = 1f
    private val maxZoom = 6f

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (bitmap == null) return false
                val factor = detector.scaleFactor
                val target = (currentScale * factor).coerceIn(baseScale, baseScale * maxZoom)
                val applied = target / currentScale
                if (applied != 1f) {
                    currentScale = target
                    drawMatrix.postScale(applied, applied, detector.focusX, detector.focusY)
                    clampAndInvalidate()
                }
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (bitmap == null) return false
                if (currentScale > baseScale * 1.2f) {
                    setScaleAt(baseScale, e.x, e.y)
                } else {
                    setScaleAt((baseScale * 2.5f).coerceAtMost(baseScale * maxZoom), e.x, e.y)
                }
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (bitmap == null || currentScale <= baseScale * 1.01f) return false
                drawMatrix.postTranslate(-distanceX, -distanceY)
                clampAndInvalidate()
                return true
            }
        }
    )

    override fun onTouchEvent(event: MotionEvent): Boolean {
        var handled = scaleDetector.onTouchEvent(event)
        handled = gestureDetector.onTouchEvent(event) || handled
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return handled || super.onTouchEvent(event)
    }

    fun setBitmap(bmp: Bitmap?) {
        bitmap = bmp
        currentScale = baseScale
        if (bmp == null) {
            drawMatrix.reset()
        } else {
            fitCenter()
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitCenter()
    }

    private fun fitCenter() {
        val bmp = bitmap ?: return
        if (width == 0 || height == 0 || bmp.width == 0 || bmp.height == 0) {
            drawMatrix.reset()
            return
        }
        val s = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        baseScale = s
        currentScale = s
        drawMatrix.reset()
        drawMatrix.postScale(s, s)
        drawMatrix.postTranslate((width - bmp.width * s) / 2f, (height - bmp.height * s) / 2f)
        invalidate()
    }

    private fun setScaleAt(target: Float, focusX: Float, focusY: Float) {
        val applied = target / currentScale
        currentScale = target
        drawMatrix.postScale(applied, applied, focusX, focusY)
        clampAndInvalidate()
    }

    private fun clampAndInvalidate() {
        val bmp = bitmap ?: return
        drawMatrix.getValues(values)
        val transX = values[Matrix.MTRANS_X]
        val transY = values[Matrix.MTRANS_Y]
        val scale = values[Matrix.MSCALE_X]
        val contentW = bmp.width * scale
        val contentH = bmp.height * scale
        var dx = 0f
        var dy = 0f
        if (contentW <= width) {
            dx = (width - contentW) / 2f - transX
        } else if (transX > 0) {
            dx = -transX
        } else if (transX + contentW < width) {
            dx = width - (transX + contentW)
        }
        if (contentH <= height) {
            dy = (height - contentH) / 2f - transY
        } else if (transY > 0) {
            dy = -transY
        } else if (transY + contentH < height) {
            dy = height - (transY + contentH)
        }
        if (dx != 0f || dy != 0f) drawMatrix.postTranslate(dx, dy)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val bmp = bitmap ?: return
        canvas.drawBitmap(bmp, drawMatrix, paint)
    }
}
