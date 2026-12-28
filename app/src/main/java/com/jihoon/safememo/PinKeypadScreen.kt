package com.jihoon.safememo

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationSet
import android.view.animation.TranslateAnimation
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jihoon.safememo.core.PinKeypad

/**
 * v1.2.0: 비밀메모 전체 화면 PIN 키패드 (카카오톡·은행 앱 스타일).
 *
 * - 맨 위 흰 막대: 왼쪽 ✕(취소) + 제목
 * - 가운데 연한 회청색 영역: 안내 문구 + 4개의 둥근 점 + (오류·힌트·보조 칩)
 * - 맨 아래 3×4 숫자 키패드: 1~9, [전체 지움] 0 [삭제] — "확인" 버튼 없음
 * - 4번째 숫자를 누르는 즉시 onSubmit 이 자동 호출된다.
 * - 틀리면 점이 짧게 흔들리고 오류 문구를 보여 준 뒤 점을 지워 바로 다시 입력할 수 있다.
 */
class PinKeypadOptions(
    val title: String,
    val prompt: String,
    val onCancel: (() -> Unit)? = null,
    val showBiometric: Boolean = false,
    val onBiometric: (() -> Unit)? = null,
    val hintText: String? = null,
    val showKeep10: Boolean = false,
    val keep10Default: Boolean = true,
    val onKeep10Changed: ((Boolean) -> Unit)? = null,
    val switchLabel: String? = null,
    val onSwitch: (() -> Unit)? = null,
    val showLongFallback: Boolean = false,
    val longFallbackLabel: String = "",
    val onLongFallback: (() -> Unit)? = null,
    val footerNote: String? = null,
    val initialError: String? = null,
    val onSubmit: (String) -> Unit
)

class PinKeypadController internal constructor(
    val view: View,
    val setBusy: (Boolean) -> Unit,
    val resetInput: () -> Unit,
    val showError: (String) -> Unit,
    val setErrorText: (String?) -> Unit,
    val setPrompt: (String) -> Unit,
    val setHint: (String?) -> Unit,
    val setBiometricVisible: (Boolean) -> Unit,
    val setSwitch: (Boolean, String?) -> Unit,
    val setLongFallbackVisible: (Boolean) -> Unit,
    val setKeep10Visible: (Boolean) -> Unit,
    val setKeep10: (Boolean) -> Unit
)

/** 예전 5~6자리 PIN·문자 비밀번호용 '긴 암호/문자 입력' 대체 대화상자 손잡이 */
class LongPinDialog internal constructor(
    val dialog: AlertDialog,
    private val edit: EditText,
    private val errorView: TextView
) {
    var okButton: Button? = null
    var busy: Boolean = false
        private set

    fun setBusy(b: Boolean) {
        busy = b
        edit.isEnabled = !b
        okButton?.isEnabled = !b
    }

    fun clearError() {
        errorView.text = ""
        errorView.visibility = View.INVISIBLE
    }

    fun showError(message: String) {
        setBusy(false)
        errorView.text = message
        errorView.visibility = View.VISIBLE
        edit.setText("")
        edit.requestFocus()
    }

    fun dismiss() {
        try {
            dialog.dismiss()
        } catch (_: Throwable) {
        }
    }

    fun dismissSilently() {
        try {
            dialog.setOnShowListener(null)
            dialog.dismiss()
        } catch (_: Throwable) {
        }
    }
}

fun buildPinKeypadScreen(context: Context, pal: Palette, opts: PinKeypadOptions): PinKeypadController {
    val density = context.resources.displayMetrics.density
    fun d(v: Int): Int = (v * density + 0.5f).toInt()
    val dark = pal.dark

    val topBarBg = if (dark) pal.surface else 0xFFFFFFFF.toInt()
    val contentBg = if (dark) pal.bg else 0xFFE9EEF2.toInt()
    val keypadBg = if (dark) pal.surface else 0xFFFFFFFF.toInt()
    val gridline = if (dark) pal.border else 0xFFE5E9EE.toInt()
    val dotEmpty = if (dark) 0xFF3A4658.toInt() else 0xFFC4CFD9.toInt()
    val dotFilled = if (dark) pal.accent else 0xFF1E2E4F.toInt()
    val digitColor = if (dark) pal.text else 0xFF11161D.toInt()
    val promptColor = if (dark) pal.text else 0xFF11161D.toInt()
    val funcColor = if (dark) pal.textSecondary else 0xFF1A1F27.toInt()
    val pillBg = if (dark) pal.surface else 0xFFFFFFFF.toInt()

    val state = PinKeypad.EntryState(PinKeypad.PIN_LENGTH)

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(contentBg)
    }

    // ---------------------------------------------------------------- 상단 막대 (✕ + 제목)
    val topBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(topBarBg)
        setPadding(d(4), 0, d(16), 0)
    }
    val cancelView = TextView(context).apply {
        text = "✕"
        textSize = 21f
        setTextColor(digitColor)
        gravity = Gravity.CENTER
        contentDescription = context.getString(R.string.common_close)
        if (opts.onCancel != null) {
            background = context.rippleBg(context.rounded(0x00000000, 0f), pal.ripple)
            isClickable = true
            isFocusable = true
            setOnClickListener { opts.onCancel.invoke() }
        } else {
            visibility = View.INVISIBLE
        }
    }
    topBar.addView(cancelView, LinearLayout.LayoutParams(d(48), d(56)))
    val titleView = context.tv(opts.title, 19f, digitColor, false, Gravity.CENTER_VERTICAL).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    topBar.addView(titleView, LinearLayout.LayoutParams(0, d(56), 1f).also { it.marginStart = d(4) })
    root.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(56)))

    // ---------------------------------------------------------------- 가운데 영역
    val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        setBackgroundColor(contentBg)
        setPadding(d(20), d(40), d(20), d(12))
    }

    val promptView = context.tv(opts.prompt, 20f, promptColor, true, Gravity.CENTER).apply {
        setLineSpacing(0f, 1.25f)
    }
    content.addView(promptView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    val dotSize = d(34)
    val dotsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }
    val dotViews = ArrayList<View>(PinKeypad.PIN_LENGTH)
    repeat(PinKeypad.PIN_LENGTH) { index ->
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotEmpty)
            }
        }
        dotsRow.addView(dot, LinearLayout.LayoutParams(dotSize, dotSize).also { lp ->
            if (index > 0) lp.marginStart = d(22)
        })
        dotViews.add(dot)
    }
    content.addView(
        dotsRow,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = d(26) }
    )

    val errorView = context.tv(opts.initialError.orEmpty(), 14.5f, pal.danger, true, Gravity.CENTER).apply {
        minHeight = d(22)
        visibility = if (opts.initialError.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
    }
    content.addView(
        errorView,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = d(14) }
    )

    val hintView = context.tv(opts.hintText.orEmpty(), 14f, pal.accent, true, Gravity.CENTER)
    hintView.visibility = if (opts.hintText.isNullOrEmpty()) View.GONE else View.VISIBLE
    content.addView(
        hintView,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = d(2) }
    )

    fun pill(text: String, active: Boolean = false): TextView =
        context.tv(text, 13.5f, if (active) pal.onAccent else pal.accent, true, Gravity.CENTER).apply {
            background = context.rippleBg(
                context.rounded(if (active) pal.accent else pillBg, 18f, if (active) null else pal.border, 1f),
                pal.ripple
            )
            setPadding(d(14), d(8), d(14), d(8))
            isClickable = true
            isFocusable = true
        }

    val bioView = pill(context.getString(R.string.pin_bio_pill)).apply {
        contentDescription = context.getString(R.string.lock_biometric_button)
        visibility = if (opts.showBiometric && opts.onBiometric != null) View.VISIBLE else View.GONE
        setOnClickListener { opts.onBiometric?.invoke() }
    }
    content.addView(bioView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = d(10) })

    val switchView = pill(opts.switchLabel.orEmpty()).apply {
        visibility = if (opts.switchLabel != null && opts.onSwitch != null) View.VISIBLE else View.GONE
        setOnClickListener { opts.onSwitch?.invoke() }
    }
    content.addView(switchView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = d(8) })

    var keep10On = opts.keep10Default
    lateinit var keep10View: TextView
    fun renderKeep10() {
        keep10View.text = (if (keep10On) "✓ " else "") + context.getString(R.string.memo_unlock_use_10min)
        keep10View.setTextColor(if (keep10On) pal.onAccent else pal.accent)
        keep10View.background = context.rippleBg(
            context.rounded(if (keep10On) pal.accent else pillBg, 18f, if (keep10On) null else pal.border, 1f),
            pal.ripple
        )
    }
    keep10View = pill("").apply {
        visibility = if (opts.showKeep10) View.VISIBLE else View.GONE
        setOnClickListener {
            keep10On = !keep10On
            renderKeep10()
            opts.onKeep10Changed?.invoke(keep10On)
        }
    }
    renderKeep10()
    content.addView(keep10View, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = d(8) })

    val longFallbackView = TextView(context).apply {
        text = opts.longFallbackLabel
        textSize = 14f
        setTextColor(pal.accent)
        setTypeface(null, Typeface.BOLD)
        paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
        gravity = Gravity.CENTER
        setPadding(d(12), d(10), d(12), d(10))
        isClickable = true
        isFocusable = true
        visibility = if (opts.showLongFallback && opts.onLongFallback != null) View.VISIBLE else View.GONE
        setOnClickListener { opts.onLongFallback?.invoke() }
    }
    content.addView(longFallbackView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = d(2) })

    if (!opts.footerNote.isNullOrEmpty()) {
        val note = context.tv(opts.footerNote, 12.5f, pal.textTertiary, false, Gravity.CENTER).apply {
            setLineSpacing(0f, 1.2f)
        }
        content.addView(
            note,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = d(8) }
        )
    }

    root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

    // ---------------------------------------------------------------- 숫자 키패드 (3×4, 확인 버튼 없음)
    val keypad = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(keypadBg)
    }
    val keys = ArrayList<View>()
    val rowH = d(70)

    fun makeKey(contentView: View, desc: String): FrameLayout =
        FrameLayout(context).apply {
            background = context.rippleBg(context.rounded(0x00000000, 0f), pal.ripple)
            isClickable = true
            isFocusable = true
            contentDescription = desc
            addView(contentView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }.also { keys.add(it) }

    fun addHLine(container: LinearLayout) {
        container.addView(
            View(context).apply { setBackgroundColor(gridline) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, d(1))
        )
    }

    fun addVLine(container: LinearLayout) {
        container.addView(
            View(context).apply { setBackgroundColor(gridline) },
            LinearLayout.LayoutParams(d(1), ViewGroup.LayoutParams.MATCH_PARENT)
        )
    }

    fun digitKey(label: String): FrameLayout {
        val tvDigit = context.tv(label, 28f, digitColor, false, Gravity.CENTER)
        return makeKey(tvDigit, label)
    }

    fun refresh() {
        val n = state.count
        for (i in dotViews.indices) {
            val gd = dotViews[i].background as GradientDrawable
            gd.setColor(if (i < n) dotFilled else dotEmpty)
        }
        val enabled = !state.busy
        for (k in keys) {
            k.isEnabled = enabled
            k.alpha = if (enabled) 1f else 0.5f
        }
    }

    fun shakeDots() {
        val dist = d(9).toFloat()
        val steps = listOf(-dist, dist, -dist * 0.6f, dist * 0.6f, 0f)
        val set = AnimationSet(false)
        var prev = 0f
        var offset = 0L
        for (s in steps) {
            val anim = TranslateAnimation(prev, s, 0f, 0f)
            anim.duration = 48
            anim.startOffset = offset
            set.addAnimation(anim)
            prev = s
            offset += 48
        }
        dotsRow.startAnimation(set)
    }

    fun onDigit(digit: Char) {
        if (state.busy) return
        root.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (errorView.visibility == View.VISIBLE) {
            errorView.text = ""
            errorView.visibility = View.INVISIBLE
        }
        val complete = state.appendDigit(digit)
        refresh()
        if (complete != null) opts.onSubmit(complete)
    }

    fun onBackspace() {
        if (state.busy) return
        if (state.backspace()) {
            root.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            refresh()
        }
    }

    fun onClearAll() {
        if (state.busy) return
        if (state.count > 0) root.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        state.clear()
        refresh()
    }

    val digitRows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9")
    )
    for ((rowIndex, row) in digitRows.withIndex()) {
        if (rowIndex > 0) addHLine(keypad)
        val rowL = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for ((colIndex, label) in row.withIndex()) {
            if (colIndex > 0) addVLine(rowL)
            val key = digitKey(label)
            key.setOnClickListener { onDigit(label[0]) }
            rowL.addView(key, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        keypad.addView(rowL, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowH))
    }
    addHLine(keypad)
    val lastRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    // 왼쪽 아래: 전체 지움 (↑ 아이콘 + 작은 이름표)
    val clearContent = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
    }
    clearContent.addView(
        View(context).apply { setBackgroundColor(funcColor) },
        LinearLayout.LayoutParams(d(20), d(2)).also { it.bottomMargin = d(1) }
    )
    clearContent.addView(context.tv("↑", 21f, funcColor, false, Gravity.CENTER))
    clearContent.addView(
        context.tv(context.getString(R.string.pin_key_clear), 10.5f, pal.textTertiary, false, Gravity.CENTER)
    )
    val clearKey = makeKey(clearContent, context.getString(R.string.pin_key_clear))
    clearKey.setOnClickListener { onClearAll() }
    lastRow.addView(clearKey, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

    addVLine(lastRow)
    val zeroKey = digitKey("0")
    zeroKey.setOnClickListener { onDigit('0') }
    lastRow.addView(zeroKey, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

    addVLine(lastRow)
    // 오른쪽 아래: 삭제 (글자 이름표)
    val delContent = context.tv(context.getString(R.string.pin_key_delete), 15.5f, funcColor, false, Gravity.CENTER)
    val delKey = makeKey(delContent, context.getString(R.string.key_backspace))
    delKey.setOnClickListener { onBackspace() }
    lastRow.addView(delKey, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

    keypad.addView(lastRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowH))
    root.addView(keypad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

    refresh()

    return PinKeypadController(
        view = root,
        setBusy = { b ->
            state.busy = b
            refresh()
        },
        resetInput = {
            state.reset()
            refresh()
        },
        showError = { message ->
            state.reset()
            errorView.text = message
            errorView.visibility = View.VISIBLE
            refresh()
            shakeDots()
            root.performHapticFeedback(HapticFeedbackConstants.REJECT)
        },
        setErrorText = { message ->
            errorView.text = message.orEmpty()
            errorView.visibility = if (message.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
        },
        setPrompt = { text -> promptView.text = text },
        setHint = { text ->
            hintView.text = text.orEmpty()
            hintView.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
        },
        setBiometricVisible = { visible ->
            bioView.visibility = if (visible && opts.onBiometric != null) View.VISIBLE else View.GONE
        },
        setSwitch = { visible, label ->
            switchView.visibility = if (visible && opts.onSwitch != null) View.VISIBLE else View.GONE
            if (label != null) switchView.text = label
        },
        setLongFallbackVisible = { visible ->
            longFallbackView.visibility = if (visible && opts.onLongFallback != null) View.VISIBLE else View.GONE
        },
        setKeep10Visible = { visible ->
            keep10View.visibility = if (visible) View.VISIBLE else View.GONE
        },
        setKeep10 = { on ->
            keep10On = on
            renderKeep10()
        }
    )
}
