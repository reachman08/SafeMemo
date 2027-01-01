package com.jihoon.safememo

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.LocaleManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.LocaleList
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import com.jihoon.safememo.core.ArchiveCodec
import com.jihoon.safememo.core.ArchiveData
import com.jihoon.safememo.core.ArchivePhoto
import com.jihoon.safememo.core.BackgroundResumePolicy
import com.jihoon.safememo.core.BackupCrypto
import com.jihoon.safememo.core.BackupExportPolicy
import com.jihoon.safememo.core.DragLockPolicy
import com.jihoon.safememo.core.DragReorder
import com.jihoon.safememo.core.MemoDedup
import com.jihoon.safememo.core.MemoDelete
import com.jihoon.safememo.core.MemoDeletePlan
import com.jihoon.safememo.core.MemoIcons
import com.jihoon.safememo.core.MemoLock
import com.jihoon.safememo.core.MemoOrder
import com.jihoon.safememo.core.MemoRecord
import com.jihoon.safememo.core.PhotoRef
import com.jihoon.safememo.core.PinHasher
import com.jihoon.safememo.core.PinKeypad
import com.jihoon.safememo.core.QuickGroups
import com.jihoon.safememo.core.RemoteIcons
import com.jihoon.safememo.core.MemoCardPrivacy
import com.jihoon.safememo.core.QuickPickMode
import com.jihoon.safememo.core.ScreenshotPolicy
import com.jihoon.safememo.core.ScrollToTopPolicy
import com.jihoon.safememo.core.TagGroup
import com.jihoon.safememo.core.TagGroups
import com.jihoon.safememo.core.TranslationPolicy
import com.jihoon.safememo.core.UpdateSecurity
import com.jihoon.safememo.core.WrongBackupPasswordException
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.ceil

/**
 * 비밀메모(SecretMemo) — 메인 화면 하나에서 화면 전환을 관리하는 단일 Activity.
 *
 * 화면: 잠금(PIN/생체) · PIN 설정 · 목록 · 편집 · 사진 뷰어 · 설정 · PIN 변경
 * 보안: FLAG_SECURE(화면 캡처/최근 앱 미리보기 차단).
 *       v1.5.7: 다른 앱 전환으로 잠시 백그라운드에 나갔다 와도 보던 메모를 그대로 둔다 —
 *       10분 해제 세션(절대 시각 quickUnlockedUntilMs)이 끝났을 때만 돌아왔을 때 잠그거나 닫는다(BackgroundResumePolicy).
 *       외부 화면(포토 피커, SAF 파일 선택/생성, 시스템 설치기, 공유 창)을 여는 동안에는
 *       Session.skipAutoLock 카운터로 잠금 검사를 건너뛴다.
 * 언어: 한국어(기본)/English/日本語 + 시스템 기본 — 설정에서 즉시 변경.
 */
class MainActivity : FragmentActivity() {

    companion object {
        private const val REQ_PICK_PHOTOS = 1001
        private const val REQ_EXPORT_BACKUP = 1002
        private const val REQ_IMPORT_BACKUP = 1003

        private const val SCREEN_LOCK = ScreenshotPolicy.SCREEN_LOCK
        private const val SCREEN_SETUP = ScreenshotPolicy.SCREEN_SETUP
        private const val SCREEN_LIST = ScreenshotPolicy.SCREEN_LIST
        private const val SCREEN_EDITOR = ScreenshotPolicy.SCREEN_EDITOR
        private const val SCREEN_VIEWER = ScreenshotPolicy.SCREEN_VIEWER
        private const val SCREEN_SETTINGS = ScreenshotPolicy.SCREEN_SETTINGS
        private const val SCREEN_CHANGE_PIN = ScreenshotPolicy.SCREEN_CHANGE_PIN
        private const val SCREEN_TAG_GROUPS = ScreenshotPolicy.SCREEN_TAG_GROUPS

        // v1.4.0 길게 눌러 여러 개 선택하는 모드
        private const val SELECT_TAGS = "tags"
        private const val SELECT_MEMOS = "memos"

        private const val MAX_PICK = 10
        private const val MAX_ATTEMPTS = 5
        private const val LOCKOUT_MS = 15_000L
        private const val THUMB_PX = 768

        private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        /** 화면 회전/테마/언어 재생성 사이에 유지되는 세션 상태 (프로세스가 죽으면 초기화 → 다시 잠금) */
        private object Session {
            var unlocked = false
            var pendingScreen: String? = null
            var skipAutoLock = 0
            /** v1.1.0 빠른 확인(10분) 만료 시각 (절대 ms). 0 이면 비활성 — 메모리에만 유지된다 */
            var quickUnlockedUntilMs = 0L
            /** v1.5.0: 방금 언어를 바꿔 다시 만들어진 화면인가 (번역 안내 토스트 1번) */
            var justSwitchedLanguage = false
            /** v1.5.4: 백업 내보내기·가져오기 파일 선택 창(ACTION_CREATE_DOCUMENT / ACTION_OPEN_DOCUMENT)을 기다리는 중인가 */
            var exportPickerOpen = false
            var importPickerOpen = false
            /** v1.5.4: 파일 선택 창을 다녀온 뒤 이어서 쓸 백업 비밀번호·가져온 파일 (화면 회전에도 유지) */
            var pendingBackupPassword: CharArray? = null
            var pendingImportBytes: ByteArray? = null
            /** v1.5.7: 목록 화면의 보던 자리(스크롤 위치·그룹/태그 필터) — 다른 앱·화면에 다녀와도 그대로 이어 본다 */
            var listScrollY = 0
            var listActiveGroupId: String? = null
            var listActiveTag: String? = null
        }

        /** 무거운 암호화/파일 작업용 공용 워커 스레드 하나 (앱 전체 공유) */
        private val worker = Executors.newSingleThreadExecutor()
    }

    private lateinit var prefs: AppPrefs
    private lateinit var vault: VaultStore
    private lateinit var pal: Palette
    private val main = Handler(Looper.getMainLooper())

    private lateinit var rootFrame: FrameLayout
    private lateinit var screenHost: FrameLayout

    private var currentScreen: String = SCREEN_LOCK

    /** v1.5.7: onStop 으로 백그라운드에 나갔다가 onResume 으로 돌아왔는지 (그때만 해제 만료를 검사한다) */
    private var resumedFromBackground = false
    /** v1.5.7: 사진·파일 선택·설치기처럼 앱이 직접 연 외부 화면에서 돌아오는 경우에는 잠금 검사를 건너뛴다 */
    private var skipLockCheckOnNextResume = false

    // 잠금 입력 상태
    private var failCount = 0
    private var lockUntil = 0L
    private var pendingAutoBiometric = false

    // 데이터
    private val memos = mutableListOf<MemoRecord>()
    /** v1.3.0+ 카테고리 그룹 (메모의 태그는 건드리지 않고 이름만 묶어 둔다. 암호화 파일 vault/tag_groups.enc) */
    private val tagGroups = mutableListOf<TagGroup>()
    private var searchQuery = ""
    /**
     * v1.5.7: 목록 필터(태그·그룹)는 Session 에 두어 다른 앱·화면에 다녀오거나 화면이 다시 만들어져도
     * 보던 그룹·필터를 그대로 유지한다.
     */
    private var activeTag: String?
        get() = Session.listActiveTag
        set(value) { Session.listActiveTag = value }
    /** 현재 목록에 걸러 보여 주는 카테고리 그룹 ID (null 이면 그룹 필터 없음) */
    private var activeGroupId: String?
        get() = Session.listActiveGroupId
        set(value) { Session.listActiveGroupId = value }
    private val thumbCache = HashMap<String, Bitmap>()
    private val thumbLoading = HashSet<String>()

    // 목록 화면 뷰
    private var listCardsHost: LinearLayout? = null
    private var listTagRow: LinearLayout? = null
    private var listTagScroll: HorizontalScrollView? = null
    private var listCountLabel: TextView? = null
    private var listQuickPill: TextView? = null
    /** v1.5.6: 빠른 확인 옆의 순서 잠금/이동 토글 알약 (🔒 순서 잠금 ↔ ↕ 순서 이동) */
    private var listDragLockPill: TextView? = null
    private var listScroll: ScrollView? = null
    private var quickTickRunnable: Runnable? = null

    // v1.5.1: 사용자가 끌어서 정한 메모 순서 (암호화 vault/memo_order.enc) + 지금 보이는 메모 목록
    private var memoOrder: List<String> = emptyList()
    private var currentVisibleMemos: List<MemoRecord> = emptyList()
    private var listMoveUpBtn: TextView? = null
    private var listMoveDownBtn: TextView? = null
    // v1.5.1: 카드 길게 누르기 → 위/아래로 끌어 순서 이동 / 길게 눌렀다 떼면 기존 멀티 선택
    private var cardPressView: View? = null
    private var cardPressCard: View? = null
    private var cardPressMemoId: String? = null
    private var cardPressDownRawX = 0f
    private var cardPressDownRawY = 0f
    private var cardPressArmed = false
    private var cardPressRunnable: Runnable? = null
    private val cardTouchSlop: Int by lazy(LazyThreadSafetyMode.NONE) { ViewConfiguration.get(this).scaledTouchSlop }
    private var dragActive = false
    private var dragCard: View? = null
    private var dragHost: ViewGroup? = null
    private var dragScroll: ScrollView? = null
    private var dragViews: MutableList<View> = ArrayList()
    private var dragIndex = -1
    // v1.5.2: 드래그를 시작한 원래 카드 인덱스 (드래그 중에는 자식 순서를 바꾸지 않는다)
    private var dragStartIndex = -1
    private var dragStartVisibleIds: List<String> = emptyList()
    private var dragFullOrder: List<String> = emptyList()
    private var dragTouchOffset = 0f
    private var dragLastRawY = 0f
    private var dragAutoScroll: Runnable? = null

    // v1.4.0: 길게 눌러 여러 개 선택 → 한 번에 그룹으로 묶기 (입력 없음)
    /** null 이면 일반 모드, [SELECT_TAGS] 면 카테고리 칩 선택, [SELECT_MEMOS] 면 메모 카드 선택 */
    private var selectionMode: String? = null
    /** 선택한 카테고리: 소문자 키 → 화면에 보여 줄 표기 */
    private val selectedTagMap = LinkedHashMap<String, String>()
    /** 선택한 메모 ID (선택한 순서) */
    private val selectedMemoIds = LinkedHashSet<String>()
    private var listSelectionBar: LinearLayout? = null
    private var listSelectionCount: TextView? = null
    private var listBundleBtn: TextView? = null
    private var listNewBtn: TextView? = null
    /** v1.4.4: 선택 모드에서 기존 그룹에 추가 (1개 이상 선택 + 그룹 1개 이상일 때만 보임) */
    private var listAddGroupBtn: TextView? = null
    /** v1.4.7: 선택 막대 '🗑 삭제' — 메모 카드 선택 중에만 보인다 (카테고리 칩 선택 때는 숨김) */
    private var listDeleteBtn: TextView? = null
    /** v1.5.6: 그룹 폴더 안에서만 보이는 '그룹에서 빼기' — 고른 메모를 이 그룹의 memoIds 에서 뺀다 */
    private var listRemoveGroupBtn: TextView? = null
    /** v1.5.6: 그룹 폴더에서 '이 그룹에 새 메모 작성' 으로 연 새 메모가 저장되면 들어갈 그룹 ID */
    private var pendingNewMemoGroupId: String? = null
    /** v1.4.1: 선택 모드 한 줄 안내 배너 ("묶을 항목 2개 이상을 눌러 선택하세요") */
    private var listSelectionHint: TextView? = null
    private var snackbarView: View? = null
    private var snackbarRunnable: Runnable? = null

    // 편집 화면
    private class DraftPhoto(
        val photoId: String,
        val fileName: String,
        var caption: String,
        val isNew: Boolean
    )

    private class Draft(
        val id: String,
        val createdAt: Long,
        val updatedAt: Long,
        val isNew: Boolean,
        var title: String,
        var body: String,
        var tagsText: String,
        var pinned: Boolean,
        var isSecret: Boolean,
        val photos: MutableList<DraftPhoto>,
        val originalPhotoIds: Set<String>,
        val originalSignature: String,
        // v1.1.0 개별 메모 비밀번호 (저장 버튼을 눌러야 MemoRecord 로 반영된다)
        var lockSalt: String? = null,
        var lockHash: String? = null,
        var lockIterations: Int = 0,
        var lockHint: String? = null,
        // v1.2.0 비밀번호 형식 (PinKeypad.FORMAT_FOUR_DIGITS / FORMAT_LONG / FORMAT_UNKNOWN)
        var lockDigits: Int = PinKeypad.FORMAT_UNKNOWN,
        // v1.4.7: 제목 옆 아이콘 (이모지 한 글자, 없으면 "")
        var icon: String = ""
    )

    private var draft: Draft? = null
    private var editorTitleEt: EditText? = null
    private var editorBodyEt: EditText? = null
    private var editorTagsEt: EditText? = null
    private var editorPinSwitch: Switch? = null
    private var editorSecretSwitch: Switch? = null
    private var editorLockValue: TextView? = null
    /** v1.4.7: 제목 입력칸 왼쪽의 44×44 아이콘 칩 */
    private var editorIconBtn: TextView? = null
    private var editorPhotosHeader: TextView? = null
    private var editorPhotosContainer: LinearLayout? = null
    private var editorSaveBtn: TextView? = null
    // v1.4.5: 제목 맨 위로 스크롤 — 편집기 스크롤뷰·내용 입력 여부·예약 토큰
    private var editorScroll: TopGuardScrollView? = null
    private var editorHadInsert = false
    private var scrollTopToken = 0

    // 뷰어
    private class ViewerPhoto(val id: String, val caption: String)

    private var viewerPhotos: List<ViewerPhoto> = emptyList()
    private var viewerIndex = 0
    private var viewerOnClose: (() -> Unit)? = null
    private var viewerImageView: ZoomableImageView? = null
    private var viewerBitmap: Bitmap? = null
    private var viewerToken = 0

    // PIN 설정 임시값
    private val pinSetupFlow = PinKeypad.SetupFlow()

    // v1.2.0 전체 화면 PIN 키패드 상태
    private var activePinController: PinKeypadController? = null
    private var modalPinActive = false
    private var modalPinCancel: (() -> Unit)? = null
    private var activeLongDialog: LongPinDialog? = null

    // 백업/업데이트 대기 상태 (v1.5.4: 백업 비밀번호·가져온 바이트는 Session 으로 옮겨 화면 회전에도 유지)
    private var pendingApkFile: File? = null
    private var updateCheckInProgress = false
    private var updateDownloadInProgress = false
    /** v1.4.7: GitHub 에서 받아 둔 제목 옆 아이콘 (null = 아직 안 읽음, 빈 목록 = 받은 것 없음) */
    private var remoteIcons: List<String>? = null
    private var iconsRefreshInProgress = false
    private var onReturnFromInstallSettings: (() -> Unit)? = null

    // v1.5.0: 온디바이스 번역 — 잠긴 메모 제외, 원본은 항상 그대로, 번역은 메모리 캐시에만
    private lateinit var translator: OnDeviceTranslatorManager
    private var editorTranslation: OnDeviceTranslatorManager.TranslatedMemo? = null
    private var editorShowingTranslation = false
    private var editorTranslationEligible = false
    private var editorTranslationKey: String? = null
    private var editorOriginalTitle: String = ""
    private var editorOriginalBody: String = ""
    private var editorBannerRow: LinearLayout? = null
    private var editorBannerLabel: TextView? = null
    private var editorTogglePill: TextView? = null
    private var programmaticEditorSet = false
    private var listTranslationStatus: TextView? = null
    private var settingsTranslationStatus: TextView? = null
    private val translationRefreshRunnable = object : Runnable {
        override fun run() {
            if (!Session.unlocked) return
            when (currentScreen) {
                SCREEN_LIST -> refreshList()
                SCREEN_SETTINGS -> renderTranslationStatus()
                SCREEN_EDITOR -> onEditorTranslationReady()
            }
        }
    }

    // 다이얼로그/진행 표시
    private val shownDialogs = mutableListOf<AlertDialog>()
    private var progressDialog: AlertDialog? = null
    private var progressTitleView: TextView? = null
    private var progressBarView: ProgressBar? = null

    // ---------------------------------------------------------------- lifecycle

    override fun attachBaseContext(newBase: Context) {
        val lang = try {
            newBase.getSharedPreferences(AppPrefs.PREF_FILE, Context.MODE_PRIVATE)
                .getString(AppPrefs.KEY_LANG, AppPrefs.DEFAULT_LANG)
        } catch (_: Throwable) {
            null
        } ?: AppPrefs.DEFAULT_LANG
        super.attachBaseContext(LocaleHelper.wrap(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = AppPrefs(this)
        setTheme(if (prefs.darkTheme) R.style.Theme_SafeMemo_Dark else R.style.Theme_SafeMemo_Light)
        super.onCreate(savedInstanceState)

        // v1.4.2: 화면 캡처 정책 — 기본값(allowScreenshots=true)에서는 일반 목록·메모·설정 화면은 스크린샷을
        // 허용하고, PIN 키패드·잠긴/비밀 메모 화면만 FLAG_SECURE 로 보호한다. (설정에서 끄면 전체 차단)
        applyCapturePolicy()
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        // 재생성 직후이면 재생성 때 남은 자동 잠금 건너뛰기 표시를 정리
        if (Session.skipAutoLock > 0) Session.skipAutoLock--

        pal = paletteFor(prefs.darkTheme)
        vault = VaultStore(this)
        // v1.5.0: 온디바이스 번역 관리자 (메모 글은 기기 밖으로 나가지 않음)
        translator = OnDeviceTranslatorManager()
        translator.onMemoTranslated = { scheduleTranslationUiRefresh() }
        translator.onStatusChanged = { renderTranslationStatus() }

        rootFrame = FrameLayout(this).apply { setBackgroundColor(pal.bg) }
        rootFrame.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }
        screenHost = FrameLayout(this)
        rootFrame.addView(screenHost, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(rootFrame)

        syncSystemLocale(prefs.appLanguage)
        cleanupOldShareFilesAsync()

        if (Session.unlocked) {
            val target = Session.pendingScreen
            Session.pendingScreen = null
            loadMemosAsync()
            if (target == SCREEN_SETTINGS) showSettings() else showList()
            if (Session.justSwitchedLanguage) {
                Session.justSwitchedLanguage = false
                main.post { showToast(R.string.settings_language_switched_translating) }
            }
        } else if (!prefs.appLockEnabled) {
            // v1.1.0 기본값: 앱 전체 잠금 꺼짐 → 앱을 열면 목록이 바로 뜬다. 잠긴 메모만 열 때 확인한다.
            Session.unlocked = true
            loadMemosAsync()
            showList()
        } else {
            val stored = PinHasher.decode(prefs.pinHash)
            if (stored == null) showPinSetup(1, null) else showLockScreen(autoBiometric = true)
        }
    }

    override fun onDestroy() {
        main.removeCallbacks(translationRefreshRunnable)
        if (::translator.isInitialized) translator.close()
        // v1.5.4: 화면 회전이 아니라 액티비티가 완전히 닫힐 때는 파일 선택 창을 기다리던 흐름과
        // 메모리에 남은 백업 비밀번호·가져온 파일을 버린다 (잠금 해제 없이 다시 열어도 남지 않게)
        if (isFinishing) {
            Session.exportPickerOpen = false
            Session.importPickerOpen = false
            clearPendingBackupPassword()
            clearPendingImportBytes()
            // v1.5.7: 뒤로 가기로 앱을 닫으면 목록의 보던 자리도 초기화한다 (다음에 열 때는 맨 위·전체 목록)
            Session.listScrollY = 0
            Session.listActiveGroupId = null
            Session.listActiveTag = null
        }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // v1.4.2: 화면에 돌아올 때마다 현재 화면 기준으로 스크린샷 허용/차단을 바로 반영
        applyCapturePolicy()
        // v1.5.7: 다른 앱에 다녀온 뒤에만 해제 시간(10분)이 지났는지 검사한다.
        // 사진 선택·파일 선택·설치기처럼 앱이 직접 연 외부 화면에서 돌아온 경우는 건드리지 않는다.
        if (resumedFromBackground) {
            resumedFromBackground = false
            val skip = skipLockCheckOnNextResume
            skipLockCheckOnNextResume = false
            if (!skip) enforceBackgroundLockOnReturn()
        }
        // v1.5.7: 다시 보일 때 빠른 확인 남은 시간·알약 표시를 지금 시각 기준으로 맞춘다
        if (Session.unlocked && currentScreen == SCREEN_LIST) refreshList()
        // 앱 전체 잠금이 꺼져 있어도, 잠긴 메모를 열려다 앱을 떠난 경우 목록으로 돌려보낸다
        if (Session.pendingScreen == SCREEN_LIST && Session.unlocked && currentScreen != SCREEN_LIST) {
            Session.pendingScreen = null
            showList()
        }
        val action = onReturnFromInstallSettings
        onReturnFromInstallSettings = null
        if (action != null && AppUpdateManager.canInstallPackages(this)) {
            action()
        }
        if (pendingAutoBiometric) {
            pendingAutoBiometric = false
            if (currentScreen == SCREEN_LOCK && !Session.unlocked && prefs.biometricEnabled &&
                BiometricHelper.canAuthenticate(this)
            ) {
                main.postDelayed({
                    if (currentScreen == SCREEN_LOCK && !Session.unlocked && !isFinishing) launchBiometricFromLock()
                }, 300)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        resumedFromBackground = true
        if (Session.skipAutoLock > 0) {
            Session.skipAutoLock--
            skipLockCheckOnNextResume = true
            return
        }
        // v1.4.0: 길게 눌러 선택 중이던 상태는 앱을 떠나면 정리한다
        rememberListScroll()
        if (dragActive) finishCardDrag(cancelled = true)
        abortCardGestureSilently()
        if (selectionMode != null) {
            clearSelectionState()
            if (currentScreen == SCREEN_LIST && Session.unlocked) refreshList()
        }
        dismissSnackbar()
        // v1.5.7: 다른 앱에 다녀와도 보던 메모를 그대로 둔다.
        // (예전에는 여기서 10분 해제를 지우고, 앱 전체 잠금을 걸고, 잠긴 메모 편집을 닫아 버려서
        //  다른 앱을 보고 돌아올 때마다 비밀번호를 다시 넣고 목록 맨 위에서 메모를 다시 찾아야 했다)
        // 10분 해제 세션은 절대 시각(quickUnlockedUntilMs)이라 백그라운드에 있는 동안에도 그대로 흐르고,
        // 돌아왔을 때(onResume) BackgroundResumePolicy 로 지났는지만 검사한다.
    }

    /**
     * v1.5.7: 다른 앱에 다녀온 뒤 돌아왔을 때의 잠금 처리.
     * - 10분 해제 세션이 아직 살아 있으면 아무것도 하지 않는다 (보던 메모 그대로).
     * - 세션이 끝났으면: 앱 시작 시 전체 잠금이 켜져 있으면 잠그고, 아니면 잠긴/비밀 메모 편집만 닫는다.
     */
    private fun enforceBackgroundLockOnReturn() {
        if (!Session.unlocked) return
        val d = draft
        val lockedMemoOpen = d != null && isDraftLocked(d) &&
            (currentScreen == SCREEN_EDITOR || currentScreen == SCREEN_VIEWER)
        val action = BackgroundResumePolicy.onReturnFromBackground(
            appLockEnabled = prefs.appLockEnabled,
            unlocked = Session.unlocked,
            sessionUntilMs = Session.quickUnlockedUntilMs,
            nowMs = System.currentTimeMillis(),
            lockedMemoOpen = lockedMemoOpen
        )
        when (action) {
            BackgroundResumePolicy.Action.LOCK_APP -> lockNow()
            BackgroundResumePolicy.Action.CLOSE_LOCKED_MEMO -> {
                if (currentScreen == SCREEN_VIEWER) {
                    viewerToken++
                    recycleViewerBitmap()
                    viewerOnClose = null
                }
                if (d != null) discardDraft(d)
                showList()
            }
            BackgroundResumePolicy.Action.NONE -> {
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // v1.5.1: 메모를 끌어 옮기는 중이면 뒤로 가기는 끌기만 취소한다
        if (dragActive) {
            finishCardDrag(cancelled = true)
            return
        }
        if (modalPinActive) {
            val cancel = modalPinCancel
            modalPinActive = false
            modalPinCancel = null
            activePinController = null
            activeLongDialog?.dismissSilently()
            activeLongDialog = null
            if (cancel != null) cancel() else showList()
            applyCapturePolicy()
            return
        }
        when (currentScreen) {
            SCREEN_EDITOR -> requestEditorBack()
            SCREEN_VIEWER -> closeViewer()
            SCREEN_SETTINGS -> showList()
            SCREEN_CHANGE_PIN -> showSettings()
            SCREEN_TAG_GROUPS -> showSettings()
            SCREEN_LIST -> {
                // v1.4.0: 선택 모드에서는 뒤로 가기가 앱을 닫지 않고 선택만 취소한다
                if (selectionMode != null) {
                    exitSelectionMode()
                    return
                }
                if (prefs.appLockEnabled) lockNow()
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
            else -> {
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
        }
    }

    private fun syncSystemLocale(lang: String) {
        try {
            val lm = getSystemService(LocaleManager::class.java)
            val desired = if (lang == "system") LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(lang)
            if (lm.applicationLocales != desired) lm.applicationLocales = desired
        } catch (_: Throwable) {
        }
    }

    /** 이전에 공유용으로 만든 cacheDir/backup 임시 파일 정리 (앱을 다시 열 때) */
    private fun cleanupOldShareFilesAsync() {
        worker.execute {
            try {
                File(cacheDir, "backup").listFiles()?.forEach { it.delete() }
            } catch (_: Throwable) {
            }
        }
    }

    private fun dp(v: Int): Int = Ui.dp(this, v)

    private fun lpMatch(h: Int = WRAP) = LinearLayout.LayoutParams(MATCH, h)
    private fun lpWrap() = LinearLayout.LayoutParams(WRAP, WRAP)
    private fun square(px: Int) = LinearLayout.LayoutParams(px, px)

    private fun showToast(res: Int) {
        Toast.makeText(this, res, Toast.LENGTH_SHORT).show()
    }

    private fun showToast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun roundOutline(radiusDp: Int) = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, dp(radiusDp).toFloat())
        }
    }

    private fun rippleOnAccent(): Int = 0x40FFFFFF

    // ---------------------------------------------------------------- dialogs

    private fun track(dialog: AlertDialog): AlertDialog {
        shownDialogs.add(dialog)
        dialog.setOnDismissListener {
            shownDialogs.remove(dialog)
            if (activeLongDialog?.dialog === dialog) activeLongDialog = null
        }
        return dialog
    }

    private fun dismissAllDialogs() {
        for (d in shownDialogs.toList()) {
            try {
                d.dismiss()
            } catch (_: Throwable) {
            }
        }
        shownDialogs.clear()
        dismissProgressDialog()
    }

    private fun dismissProgressDialog() {
        try {
            progressDialog?.dismiss()
        } catch (_: Throwable) {
        }
        progressDialog = null
        progressTitleView = null
        progressBarView = null
    }

    private fun showAlertText(title: String, message: String = "", positiveRes: Int = R.string.common_ok, onPositive: (() -> Unit)? = null) {
        val b = AlertDialog.Builder(this)
        if (title.isNotEmpty()) b.setTitle(title)
        if (message.isNotEmpty()) b.setMessage(message)
        b.setPositiveButton(positiveRes) { _, _ -> onPositive?.invoke() }
        val dlg = b.create()
        dlg.show()
        track(dlg)
    }

    private fun showProgressDialog(title: String, message: String, indeterminate: Boolean = true): AlertDialog {
        dismissProgressDialog()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(18))
        }
        val t = tv(title, 18f, pal.text, true)
        col.addView(t, lpMatch())
        val tint = android.content.res.ColorStateList.valueOf(pal.accent)
        val pb = if (indeterminate) {
            ProgressBar(this).apply {
                isIndeterminate = true
                indeterminateTintList = tint
            }
        } else {
            ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = false
                max = 100
                progressTintList = tint
            }
        }
        col.addView(pb, lpMatch(if (indeterminate) dp(44) else dp(12)).also { it.topMargin = dp(16) })
        val msg = tv(message, 14f, pal.textSecondary)
        col.addView(msg, lpMatch().also { it.topMargin = dp(12) })
        val dlg = AlertDialog.Builder(this).setView(col).setCancelable(false).create()
        dlg.setCanceledOnTouchOutside(false)
        dlg.show()
        progressDialog = dlg
        progressTitleView = t
        progressBarView = pb
        return dlg
    }

    // ---------------------------------------------------------------- lock

    /** 빠른 확인(10분)이 아직 유효한가 — 메모리에만 유지되는 세션 시각으로 판단 */
    private fun isQuickUnlocked(): Boolean =
        MemoLock.isSessionActive(Session.quickUnlockedUntilMs, System.currentTimeMillis())

    private fun activateQuickUnlock() {
        Session.quickUnlockedUntilMs = MemoLock.newSessionUntil(System.currentTimeMillis())
    }

    private fun clearQuickUnlock() {
        Session.quickUnlockedUntilMs = 0L
    }

    private fun isDraftLocked(d: Draft): Boolean = d.isSecret || !d.lockHash.isNullOrBlank()

    private fun lockNow() {
        if (!Session.unlocked) return
        Session.unlocked = false
        clearQuickUnlock()
        clearSelectionState()
        dismissSnackbar()
        // 저장하지 않은 새 사진 파일 정리
        draft?.let { d ->
            for (p in d.photos) if (p.isNew) safeDeletePhotoAsync(p.photoId)
        }
        draft = null
        editorTitleEt = null; editorBodyEt = null; editorTagsEt = null; editorPinSwitch = null; editorSecretSwitch = null
        editorLockValue = null; editorIconBtn = null
        editorPhotosHeader = null; editorPhotosContainer = null; editorSaveBtn = null
        memos.clear()
        tagGroups.clear()
        // v1.5.1: 메모 순서·끌기 상태도 메모리에서 비운다 (다음에 열 때 암호화 파일에서 다시 읽음)
        memoOrder = emptyList()
        currentVisibleMemos = emptyList()
        abortCardGestureSilently()
        // v1.5.7: 잠그면 목록의 보던 자리(그룹·태그 필터·스크롤)도 처음으로 되돌린다
        activeGroupId = null
        activeTag = null
        Session.listScrollY = 0
        // v1.5.0: 잠그면 번역 캐시도 메모리에서 지운다
        main.removeCallbacks(translationRefreshRunnable)
        if (::translator.isInitialized) translator.clearCache()
        editorTranslation = null
        editorShowingTranslation = false
        editorBannerRow = null; editorBannerLabel = null; editorTogglePill = null
        clearThumbCache()
        recycleViewerBitmap()
        activeLongDialog = null
        clearModalPinState()
        dismissAllDialogs()
        // v1.5.4: 백업 파일 선택 창(Google 드라이브·BeeFiles 등)을 기다리는 동안에는
        // 그 흐름이 돌아와서 쓸 백업 비밀번호·가져온 파일을 지우지 않는다 — 지우면 저장 결과를 조용히 잃는다.
        // (runExport() 가 vault 에서 직접 읽어 백업을 마친 뒤 성공·실패 모두 비워 버린다)
        if (!Session.exportPickerOpen) clearPendingBackupPassword()
        if (!Session.importPickerOpen) clearPendingImportBytes()
        showLockScreen(autoBiometric = true)
    }

    private fun clearThumbCache() {
        for (b in thumbCache.values) {
            try {
                if (!b.isRecycled) b.recycle()
            } catch (_: Throwable) {
            }
        }
        thumbCache.clear()
        thumbLoading.clear()
    }

    private fun unlockAndShowList() {
        if (Session.unlocked) return
        Session.unlocked = true
        failCount = 0
        // 앱 잠금을 PIN·지문으로 풀면 10분 빠른 확인도 함께 시작된다
        activateQuickUnlock()
        memos.clear()
        clearThumbCache()
        loadMemosAsync()
        showList()
    }

    private fun loadMemosAsync() {
        worker.execute {
            val loaded = try {
                vault.loadMemos()
            } catch (_: Throwable) {
                emptyList()
            }
            val loadedGroups = try {
                vault.loadTagGroups()
            } catch (_: Throwable) {
                emptyList()
            }
            // v1.5.1: 사용자 지정 메모 순서 — 없거나 손상된 파일이면 빈 목록(기본 정렬)
            val savedOrder = try {
                vault.loadMemoOrder()
            } catch (_: Throwable) {
                emptyList()
            }
            // 지워진 메모 ID 는 불러올 때 바로 정리하고, 달라졌으면 다시 암호화 저장한다
            val prunedOrder = MemoOrder.prune(savedOrder, loaded.map { it.id })
            if (prunedOrder != savedOrder) {
                try {
                    vault.saveMemoOrder(prunedOrder)
                } catch (_: Throwable) {
                }
            }
            try {
                vault.deleteOrphanPhotos(loaded.flatMap { it.photoIds }.toSet())
            } catch (_: Throwable) {
            }
            main.post {
                if (!Session.unlocked) return@post
                memos.clear()
                memos.addAll(loaded)
                tagGroups.clear()
                tagGroups.addAll(loadedGroups)
                memoOrder = prunedOrder
                when (currentScreen) {
                    SCREEN_LIST -> refreshList()
                    SCREEN_SETTINGS -> showSettings()
                    SCREEN_TAG_GROUPS -> showTagGroups()
                }
                // v1.5.0: 현재 앱 언어 기준으로 번역이 필요한(잠기지 않은) 메모를 백그라운드에서 준비
                warmUpTranslations()
            }
        }
    }

    // ---------------------------------------------------------------- PIN keypad helpers (v1.2.0)

    private fun clearModalPinState() {
        activePinController = null
        modalPinActive = false
        modalPinCancel = null
        applyCapturePolicy()
    }

    private fun presentPinScreen(controller: PinKeypadController, modalCancel: (() -> Unit)? = null) {
        rememberListScroll()
        dismissSnackbar()
        activePinController = controller
        modalPinActive = modalCancel != null
        modalPinCancel = modalCancel
        screenHost.removeAllViews()
        screenHost.addView(controller.view, FrameLayout.LayoutParams(MATCH, MATCH))
        applyCapturePolicy()
    }

    /**
     * v1.4.2: 지금 화면에 맞게 FLAG_SECURE 를 켜거나 끈다 (앱 재시작 없이 즉시 적용).
     * - allowScreenshots=true(기본): 일반 목록 · 잠기지 않은 메모 편집/사진 · 설정 · 그룹 관리 → 허용
     * - PIN 키패드 화면 · 잠긴/비밀 메모 편집/사진 → 항상 차단
     * - allowScreenshots=false: 모든 화면 차단
     */
    private fun applyCapturePolicy() {
        if (!::prefs.isInitialized) return
        val w = window ?: return
        val lockedMemoOpen = draft?.let { isDraftLocked(it) } ?: false
        val block = ScreenshotPolicy.shouldBlockCapture(
            allowScreenshots = prefs.allowScreenshots,
            screen = currentScreen,
            lockedMemoOpen = lockedMemoOpen,
            pinKeypadActive = modalPinActive
        )
        val secureNow = (w.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        if (block && !secureNow) {
            w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else if (!block && secureNow) {
            w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    /**
     * v1.4.2: 비밀번호를 입력하는 대화상자(긴 암호·개별 비밀번호·백업 비밀번호)는 별도 창(window)이라
     * 활동 창의 FLAG_SECURE 가 닿지 않는다 → 항상 따로 FLAG_SECURE 를 걸어 보호한다.
     */
    private fun protectPasswordDialog(dlg: AlertDialog) {
        try {
            dlg.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } catch (_: Throwable) {
        }
    }

    private fun keypad(opts: PinKeypadOptions): PinKeypadController = buildPinKeypadScreen(this, pal, opts)

    /**
     * 예전 5~6자리 PIN · 4자리 숫자가 아닌 비밀번호를 입력하는 대체 대화상자.
     * 확인 버튼이 있는 일반 입력란이다 — 숫자 키패드 화면의 '긴 암호/문자 입력' 링크로만 열린다.
     */
    private fun showLongPinDialog(
        title: String,
        desc: String,
        hint: String,
        numeric: Boolean,
        errorMessage: String? = null,
        onSubmit: (String, LongPinDialog) -> Unit
    ): LongPinDialog {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
        }
        col.addView(tv(desc, 14f, pal.textSecondary).apply { setLineSpacing(0f, 1.2f) }, lpMatch())
        val rowPair = buildPasswordRow(hint, numeric)
        col.addView(rowPair.first, lpMatch().also { it.topMargin = dp(12) })
        val errorView = tv(errorMessage.orEmpty(), 13.5f, pal.danger, true).apply {
            visibility = if (errorMessage.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
        }
        col.addView(errorView, lpMatch().also { it.topMargin = dp(8) })
        val dlg = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(col)
            .setPositiveButton(R.string.key_confirm, null)
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        val handle = LongPinDialog(dlg, rowPair.second, errorView)
        dlg.setOnShowListener {
            val okBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            handle.okButton = okBtn
            okBtn.setOnClickListener {
                if (handle.busy) return@setOnClickListener
                val input = rowPair.second.text.toString()
                if (input.isEmpty()) {
                    handle.showError(getString(R.string.pin_enter_required))
                } else {
                    handle.clearError()
                    onSubmit(input, handle)
                }
            }
        }
        dlg.setOnCancelListener {
            if (activeLongDialog === handle) activeLongDialog = null
        }
        dlg.show()
        protectPasswordDialog(dlg)
        track(dlg)
        activeLongDialog = handle
        return handle
    }

    /** 열 때 확인된 비밀번호 형식(4자리 숫자 / 긴·문자)을 메모에 기록해 다음부터 알맞은 입력 화면을 먼저 보여 준다 */
    private fun rememberMemoLockFormat(m: MemoRecord, format: Int) {
        if (m.lockDigits == format) return
        val updated = m.copy(lockDigits = format)
        val idx = memos.indexOfFirst { it.id == m.id }
        if (idx >= 0) memos[idx] = updated
        worker.execute {
            try {
                vault.saveMemo(updated)
            } catch (_: Throwable) {
            }
        }
    }

    // ---------------------------------------------------------------- lock (v1.2.0 숫자만 누르면 바로 확인)

    private fun showLockScreen(autoBiometric: Boolean) {
        currentScreen = SCREEN_LOCK
        clearModalPinState()
        activeLongDialog?.dismissSilently()
        activeLongDialog = null
        val stored = PinHasher.decode(prefs.pinHash)
        if (stored == null) {
            showPinSetup(1, null)
            return
        }
        val canBio = prefs.biometricEnabled && BiometricHelper.canAuthenticate(this)
        val fmt = prefs.pinFormat
        lateinit var controller: PinKeypadController

        fun openLong() {
            if (activePinController !== controller) return
            if (SystemClock.elapsedRealtime() < lockUntil) return
            showLongPinDialog(
                title = getString(R.string.app_name),
                desc = getString(R.string.memo_unlock_desc_master),
                hint = getString(R.string.memo_unlock_master_hint),
                numeric = true,
                onSubmit = { input, dlg ->
                    if (SystemClock.elapsedRealtime() < lockUntil) {
                        dlg.dismissSilently()
                    } else if (!PinHasher.isValidPin(input)) {
                        dlg.showError(getString(R.string.pin_create_invalid))
                    } else {
                        dlg.clearError()
                        dlg.setBusy(true)
                        worker.execute {
                            val ok = PinHasher.verify(input, stored)
                            main.post {
                                if (currentScreen != SCREEN_LOCK || activePinController !== controller) {
                                    dlg.dismissSilently()
                                    return@post
                                }
                                if (ok) {
                                    dlg.dismiss()
                                    failCount = 0
                                    prefs.pinFormat = PinKeypad.formatOf(input)
                                    controller.setBusy(false)
                                    controller.resetInput()
                                    unlockAndShowList()
                                } else {
                                    onLockAttemptFailed(controller, dlg)
                                }
                            }
                        }
                    }
                }
            )
        }

        val c = keypad(
            PinKeypadOptions(
                title = getString(R.string.app_name),
                prompt = getString(R.string.pin_prompt),
                onCancel = null,
                showBiometric = canBio,
                onBiometric = { launchBiometricFromLock() },
                showLongFallback = PinKeypad.showsLongFallback(fmt),
                longFallbackLabel = getString(R.string.pin_long_fallback),
                onLongFallback = { openLong() },
                footerNote = getString(R.string.lock_secure_note),
                onSubmit = { pin -> verifyLockPin(pin, stored, controller) }
            )
        )
        controller = c
        presentPinScreen(c)
        if (autoBiometric && canBio) pendingAutoBiometric = true
        if (fmt == PinKeypad.FORMAT_LONG) main.post { if (activePinController === c) openLong() }
    }

    private fun verifyLockPin(pin: String, stored: PinHasher.StoredPin, screen: PinKeypadController) {
        if (SystemClock.elapsedRealtime() < lockUntil) {
            screen.resetInput()
            return
        }
        screen.setErrorText(null)
        screen.setBusy(true)
        worker.execute {
            val ok = PinHasher.verify(pin, stored)
            main.post {
                if (currentScreen != SCREEN_LOCK || activePinController !== screen) return@post
                if (ok) {
                    failCount = 0
                    prefs.pinFormat = PinKeypad.FORMAT_FOUR_DIGITS
                    screen.setBusy(false)
                    screen.resetInput()
                    unlockAndShowList()
                } else {
                    onLockAttemptFailed(screen, null)
                }
            }
        }
    }

    private fun onLockAttemptFailed(screen: PinKeypadController, longDlg: LongPinDialog?) {
        failCount++
        if (failCount >= MAX_ATTEMPTS) {
            failCount = 0
            lockUntil = SystemClock.elapsedRealtime() + LOCKOUT_MS
            longDlg?.dismissSilently()
            startLockoutCountdown(screen)
        } else if (longDlg != null) {
            longDlg.showError(getString(R.string.lock_wrong_pin))
        } else {
            screen.showError(getString(R.string.lock_wrong_pin))
        }
    }

    private fun startLockoutCountdown(screen: PinKeypadController) {
        screen.setBusy(true)
        screen.resetInput()
        val tick = object : Runnable {
            override fun run() {
                if (currentScreen != SCREEN_LOCK || activePinController !== screen) return
                val remainMs = lockUntil - SystemClock.elapsedRealtime()
                if (remainMs <= 0) {
                    screen.setErrorText(null)
                    screen.setBusy(false)
                    screen.resetInput()
                    return
                }
                val sec = ceil(remainMs / 1000.0).toInt().coerceAtLeast(1)
                screen.setErrorText(getString(R.string.lock_too_many_attempts, sec))
                main.postDelayed(this, 250)
            }
        }
        main.post(tick)
    }
    // ---------------------------------------------------------------- biometric

    private fun launchBiometricFromLock() {
        if (!prefs.biometricEnabled || !BiometricHelper.canAuthenticate(this)) return
        launchBiometric(
            title = getString(R.string.biometric_unlock_title),
            subtitle = getString(R.string.biometric_unlock_subtitle),
            onSuccess = {
                if (currentScreen == SCREEN_LOCK && !Session.unlocked) unlockAndShowList()
            },
            onFailure = {
                if (currentScreen == SCREEN_LOCK) showToast(R.string.biometric_failed)
            }
        )
    }

    private fun launchBiometric(
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFailure: () -> Unit = {}
    ) {
        if (!BiometricHelper.canAuthenticate(this)) {
            onFailure()
            return
        }
        val executor = Executor { r -> main.post(r) }
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_CANCELED
                    ) {
                        onFailure()
                    }
                }

                override fun onAuthenticationFailed() {
                    // 한 번의 지문 불일치: 프롬프트가 열린 채로 재시도 가능하므로 아무것도 하지 않는다
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText(getString(R.string.biometric_negative_pin))
            .setAllowedAuthenticators(BiometricHelper.ALLOWED_AUTHENTICATORS)
            .setConfirmationRequired(false)
            .build()
        try {
            prompt.authenticate(info)
        } catch (_: Throwable) {
            onFailure()
        }
    }

    // ---------------------------------------------------------------- PIN setup / change

    // ---------------------------------------------------------------- PIN setup / change (v1.2.0)

    private fun showPinSetup(step: Int, errorMessage: String?) {
        rememberListScroll()
        currentScreen = SCREEN_SETUP
        if (step == 1) pinSetupFlow.reset()
        val prompt = getString(if (step == 1) R.string.setup_pin_desc1 else R.string.setup_pin_desc2)
        lateinit var controller: PinKeypadController
        val c = keypad(
            PinKeypadOptions(
                title = getString(R.string.setup_pin_title),
                prompt = prompt,
                initialError = errorMessage,
                footerNote = getString(R.string.setup_pin_note),
                onSubmit = { pin ->
                    if (step == 1) {
                        if (pinSetupFlow.submitFirst(pin)) showPinSetup(2, null)
                    } else if (!pinSetupFlow.submitConfirm(pin)) {
                        showPinSetup(1, getString(R.string.setup_pin_mismatch))
                    } else {
                        controller.setBusy(true)
                        worker.execute {
                            val stored = PinHasher.create(pin, PinHasher.DEFAULT_ITERATIONS)
                            val encoded = PinHasher.encode(stored)
                            main.post {
                                prefs.pinHash = encoded
                                prefs.pinFormat = PinKeypad.FORMAT_FOUR_DIGITS
                                pinSetupFlow.reset()
                                showToast(R.string.setup_pin_saved)
                                unlockAndShowList()
                            }
                        }
                    }
                }
            )
        )
        controller = c
        presentPinScreen(c)
    }

    private fun showChangePinCurrent() {
        currentScreen = SCREEN_CHANGE_PIN
        clearModalPinState()
        val stored = PinHasher.decode(prefs.pinHash)
        if (stored == null) {
            showSettings()
            return
        }
        val fmt = prefs.pinFormat
        lateinit var controller: PinKeypadController

        fun openLong() {
            if (activePinController !== controller) return
            showLongPinDialog(
                title = getString(R.string.pinchange_title),
                desc = getString(R.string.pinchange_current),
                hint = getString(R.string.memo_unlock_master_hint),
                numeric = true,
                onSubmit = { input, dlg ->
                    if (!PinHasher.isValidPin(input)) {
                        dlg.showError(getString(R.string.pin_create_invalid))
                    } else {
                        dlg.clearError()
                        dlg.setBusy(true)
                        worker.execute {
                            val ok = PinHasher.verify(input, stored)
                            main.post {
                                if (currentScreen != SCREEN_CHANGE_PIN || activePinController !== controller) {
                                    dlg.dismissSilently()
                                    return@post
                                }
                                if (ok) {
                                    dlg.dismiss()
                                    prefs.pinFormat = PinKeypad.formatOf(input)
                                    showChangePinNew(null)
                                } else {
                                    dlg.showError(getString(R.string.lock_wrong_pin))
                                }
                            }
                        }
                    }
                }
            )
        }

        val c = keypad(
            PinKeypadOptions(
                title = getString(R.string.pinchange_title),
                prompt = getString(R.string.pinchange_current),
                onCancel = { showSettings() },
                showLongFallback = PinKeypad.showsLongFallback(fmt),
                longFallbackLabel = getString(R.string.pin_long_fallback),
                onLongFallback = { openLong() },
                onSubmit = { pin ->
                    controller.setErrorText(null)
                    controller.setBusy(true)
                    worker.execute {
                        val ok = PinHasher.verify(pin, stored)
                        main.post {
                            if (currentScreen != SCREEN_CHANGE_PIN || activePinController !== controller) return@post
                            if (ok) {
                                prefs.pinFormat = PinKeypad.FORMAT_FOUR_DIGITS
                                showChangePinNew(null)
                            } else {
                                controller.showError(getString(R.string.lock_wrong_pin))
                            }
                        }
                    }
                }
            )
        )
        controller = c
        presentPinScreen(c)
        if (fmt == PinKeypad.FORMAT_LONG) main.post { if (activePinController === c) openLong() }
    }

    private fun showChangePinNew(errorMessage: String?) {
        currentScreen = SCREEN_CHANGE_PIN
        pinSetupFlow.reset()
        val c = keypad(
            PinKeypadOptions(
                title = getString(R.string.pinchange_title),
                prompt = getString(R.string.pinchange_new),
                onCancel = { showSettings() },
                initialError = errorMessage,
                onSubmit = { pin -> if (pinSetupFlow.submitFirst(pin)) showChangePinConfirm(pin) }
            )
        )
        presentPinScreen(c)
    }

    private fun showChangePinConfirm(firstPin: String) {
        currentScreen = SCREEN_CHANGE_PIN
        lateinit var controller: PinKeypadController
        val c = keypad(
            PinKeypadOptions(
                title = getString(R.string.pinchange_title),
                prompt = getString(R.string.pinchange_confirm),
                onCancel = { showChangePinNew(null) },
                onSubmit = { pin ->
                    if (!pinSetupFlow.submitConfirm(pin)) {
                        showChangePinNew(getString(R.string.setup_pin_mismatch))
                    } else {
                        controller.setBusy(true)
                        worker.execute {
                            val stored = PinHasher.create(pin, PinHasher.DEFAULT_ITERATIONS)
                            val encoded = PinHasher.encode(stored)
                            main.post {
                                prefs.pinHash = encoded
                                prefs.pinFormat = PinKeypad.FORMAT_FOUR_DIGITS
                                showToast(R.string.pinchange_done)
                                showSettings()
                            }
                        }
                    }
                }
            )
        )
        controller = c
        presentPinScreen(c)
    }

    // ---------------------------------------------------------------- list

    private fun iconBtn(symbol: String, desc: String): TextView =
        tv(symbol, 19f, pal.text, false, Gravity.CENTER).apply {
            contentDescription = desc
            background = rippleBg(rounded(pal.surface, 14f, pal.border, 1f), pal.ripple)
            isClickable = true
            isFocusable = true
        }

    private fun showList() {
        currentScreen = SCREEN_LIST
        clearModalPinState()
        screenHost.removeAllViews()
        listCardsHost = null; listTagRow = null; listTagScroll = null; listCountLabel = null; listQuickPill = null
        listDragLockPill = null
        listScroll = null
        listSelectionBar = null; listSelectionCount = null; listBundleBtn = null; listNewBtn = null
        listAddGroupBtn = null; listDeleteBtn = null; listRemoveGroupBtn = null
        listSelectionHint = null
        pendingNewMemoGroupId = null
        listTranslationStatus = null
        listMoveUpBtn = null; listMoveDownBtn = null
        currentVisibleMemos = emptyList()
        abortCardGestureSilently()
        settingsTranslationStatus = null
        editorBannerRow = null; editorBannerLabel = null; editorTogglePill = null
        editorTranslation = null; editorShowingTranslation = false
        clearSelectionState()
        dismissSnackbar()
        // v1.4.2: 검색창은 showList 때마다 빈 채로 새로 만들어지므로 검색어 상태도 함께 비운다.
        // (예전에는 보이지 않는 검색어가 남아 목록이 조용히 걸러져, 묶은 뒤 결과가 안 보이는 원인이 됐다)
        searchQuery = ""
        editorTitleEt = null; editorBodyEt = null; editorTagsEt = null; editorPinSwitch = null; editorSecretSwitch = null
        editorLockValue = null; editorIconBtn = null
        editorPhotosHeader = null; editorPhotosContainer = null; editorSaveBtn = null

        val root = FrameLayout(this).apply { setBackgroundColor(pal.bg) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(10), dp(10), dp(4))
        }
        header.addView(tv(getString(R.string.app_name), 26f, pal.text, true), LinearLayout.LayoutParams(0, WRAP, 1f))
        if (prefs.appLockEnabled) {
            val lockBtn = iconBtn("🔒", getString(R.string.list_lock_button))
            lockBtn.setOnClickListener { lockNow() }
            header.addView(lockBtn, square(dp(46)).also { it.marginStart = dp(2) })
        }
        val setBtn = iconBtn("⚙", getString(R.string.list_settings_desc))
        setBtn.setOnClickListener { showSettings() }
        header.addView(setBtn, square(dp(46)).also { it.marginStart = dp(4) })
        col.addView(header)

        // 왼손잡이 배려: 빠른 확인/지금 잠그기 알약 버튼 — 화면 왼쪽 위, 왼손 엄지가 바로 닿는 자리
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(2))
        }
        val quickPill = TextView(this).apply {
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(13), dp(10), dp(13), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { onQuickPillClick() }
        }
        listQuickPill = quickPill
        quickRow.addView(quickPill, lpWrap())
        // v1.5.6: 오른쪽 바로 옆에 순서 잠금 알약 — 왼손 엄지가 닿는 왼쪽 위, 스크롤 중 멋대로 순서가 바뀌지 않게 한다
        val dragLockPill = TextView(this).apply {
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(13), dp(10), dp(13), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { onDragLockPillClick() }
        }
        listDragLockPill = dragLockPill
        quickRow.addView(dragLockPill, lpWrap().also { it.marginStart = dp(8) })
        col.addView(quickRow)

        val search = EditText(this).apply {
            hint = getString(R.string.list_search_hint)
            setHintTextColor(pal.textTertiary)
            setTextColor(pal.text)
            textSize = 17f
            isSingleLine = true
            background = rounded(pal.surface, 14f, pal.border, 1f)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            contentDescription = getString(R.string.list_search_hint)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString() ?: ""
                refreshList()
            }
        })
        col.addView(search, lpMatch().also { it.setMargins(dp(16), dp(4), dp(16), dp(4)) })

        val tagScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
        }
        val tagRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(2), dp(16), dp(2))
        }
        tagScroll.addView(tagRow, ViewGroup.LayoutParams(WRAP, WRAP))
        col.addView(tagScroll, lpMatch())
        listTagScroll = tagScroll
        listTagRow = tagRow

        val countLabel = tv("", 13f, pal.textTertiary).apply { setPadding(dp(20), dp(2), dp(20), dp(2)) }
        col.addView(countLabel)
        listCountLabel = countLabel

        // v1.5.0: 온디바이스 번역 진행/모델 다운로드/오류 한 줄 상태 (필요할 때만 보임 · 누르면 다시 시도)
        val transStatus = tv("", 13f, pal.accent, true).apply {
            setPadding(dp(20), dp(3), dp(20), dp(3))
            setLineSpacing(0f, 1.15f)
            visibility = View.GONE
            isClickable = true
            isFocusable = true
        }
        col.addView(transStatus, lpMatch())
        listTranslationStatus = transStatus

        // v1.4.1: 선택 모드 한 줄 힌트 배너 — 2개 이상 고르면 사라진다 (v1.4.2: 모드에 맞는 문구, 2줄까지)
        val hintBanner = tv(getString(R.string.quick_select_hint), 14f, pal.accent, true).apply {
            background = rounded(pal.surface2, 12f, pal.accent, 1f)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        col.addView(hintBanner, lpMatch().also { it.setMargins(dp(16), dp(2), dp(16), dp(4)) })
        listSelectionHint = hintBanner

        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val cardsHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(110))
        }
        scroll.addView(cardsHost, ViewGroup.LayoutParams(MATCH, WRAP))
        col.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        listCardsHost = cardsHost
        listScroll = scroll
        // v1.5.7: 다른 화면·다른 앱에 다녀와도 보던 스크롤 위치를 그대로 이어 본다
        val restoreScrollY = Session.listScrollY

        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        // 왼손잡이 배려: 주요 동작(+ 새 메모)은 왼쪽 아래
        // v1.4.4: 그룹 폴더 안에서 '+ 새 메모'를 누르면 그 그룹의 대표 태그가 미리 붙어 폴더 안에 저장된다
        val newBtn = btn(
            getString(R.string.list_new_memo),
            rippleBg(rounded(pal.accent, 18f), rippleOnAccent()),
            pal.onAccent, 19f, 58
        ).apply {
            elevation = dp(6).toFloat()
            setPadding(dp(26), 0, dp(26), 0)
            setOnClickListener { openNewMemoForCurrentView() }
        }
        root.addView(newBtn, FrameLayout.LayoutParams(WRAP, dp(58), Gravity.BOTTOM or Gravity.START).also {
            it.setMargins(dp(18), 0, 0, dp(22))
        })
        listNewBtn = newBtn

        // v1.4.0: 길게 눌러 고른 항목을 왼쪽 아래 떠 있는 막대에서 한 번에 묶는다 (제목 입력 없음)
        // v1.4.4: 기존 그룹이 있으면 '➕ 그룹에 추가'가 함께 보인다 (1개부터). 취소는 윗줄 오른쪽으로 옮겨 두 버튼이 나란히 들어간다.
        val selCount = tv("", 13f, pal.accent, true)
        val bundleBtn = btn(
            getString(R.string.quick_bundle_btn),
            rippleBg(rounded(pal.accent, 14f), rippleOnAccent()),
            pal.onAccent, 15f, 46
        ).apply {
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { onBundleClick() }
        }
        val addGroupBtn = btn(
            getString(R.string.group_add_to_btn),
            rippleBg(rounded(pal.surface, 14f, pal.accent, 1.5f), pal.ripple),
            pal.accent, 15f, 46
        ).apply {
            setPadding(dp(12), 0, dp(12), 0)
            visibility = View.GONE
            setOnClickListener { onAddToGroupClick() }
        }
        // v1.4.7: 선택한 메모를 목록에서 바로 삭제 — 왼손 엄지가 닿는 선택 막대 안, 빨간 전체 너비 버튼.
        // 메모 카드를 고를 때(SELECT_MEMOS)만 보이고, 카테고리 칩 선택 중에는 절대 보이지 않는다.
        // 버튼을 나란히 3개 두면 좁은 폰에서 글자가 잘리므로 '그룹으로 묶기 · 그룹에 추가' 아랫줄에 둔다.
        val deleteBtn = btn(
            getString(R.string.delete_selected_btn),
            rippleBg(rounded(pal.chip, 14f, pal.border, 1f), pal.ripple),
            pal.textTertiary, 16f, 46
        ).apply {
            setPadding(dp(12), 0, dp(12), 0)
            visibility = View.GONE
            isEnabled = false
            isClickable = false
            setOnClickListener { onDeleteSelectedClick() }
        }
        // v1.5.6: 그룹 폴더 안에서 고른 메모를 그 그룹에서 빼는 버튼 — 왼쪽 정렬, 메모 선택 중에만 보인다
        val removeGroupBtn = btn(
            getString(R.string.group_remove_from_btn),
            rippleBg(rounded(pal.surface, 14f, pal.accent, 1.5f), pal.ripple),
            pal.accent, 16f, 46
        ).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(12), 0)
            visibility = View.GONE
            isEnabled = false
            isClickable = false
            setOnClickListener { onRemoveFromGroupClick() }
        }
        val cancelBtn = tv(getString(R.string.quick_cancel_btn), 14f, pal.textSecondary, true, Gravity.CENTER).apply {
            background = rippleBg(rounded(pal.surface, 12f, pal.border, 1f), pal.ripple)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            minHeight = dp(40)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { exitSelectionMode() }
        }
        // v1.5.1: 메모를 1개만 골랐을 때 ↑ ↓ 로 한 칸씩 순서를 옮기는 콤팩트 버튼 (전체 · 📁 그룹 폴더)
        val moveUpBtn = tv("↑", 16f, pal.accent, true, Gravity.CENTER).apply {
            contentDescription = getString(R.string.list_reorder_up_desc)
            background = rippleBg(rounded(pal.surface, 11f, pal.accent, 1.5f), pal.ripple)
            minWidth = dp(44)
            minHeight = dp(40)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { onMoveSelectedClick(up = true) }
        }
        val moveDownBtn = tv("↓", 16f, pal.accent, true, Gravity.CENTER).apply {
            contentDescription = getString(R.string.list_reorder_down_desc)
            background = rippleBg(rounded(pal.surface, 11f, pal.accent, 1.5f), pal.ripple)
            minWidth = dp(44)
            minHeight = dp(40)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { onMoveSelectedClick(up = false) }
        }
        val selTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        selTopRow.addView(selCount, LinearLayout.LayoutParams(0, WRAP, 1f))
        selTopRow.addView(moveUpBtn, lpWrap().also { it.marginStart = dp(6) })
        selTopRow.addView(moveDownBtn, lpWrap().also { it.marginStart = dp(4) })
        selTopRow.addView(cancelBtn, lpWrap().also { it.marginStart = dp(6) })
        val selRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        selRow.addView(bundleBtn, lpWrap())
        selRow.addView(addGroupBtn, lpWrap().also { it.marginStart = dp(6) })
        val selBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(pal.surface2, 20f, pal.accent, 1.5f)
            setPadding(dp(14), dp(10), dp(12), dp(10))
            elevation = dp(8).toFloat()
            visibility = View.GONE
            alpha = 0f
        }
        selBar.addView(selTopRow, lpMatch())
        selBar.addView(selRow, lpWrap().also { it.topMargin = dp(6) })
        selBar.addView(removeGroupBtn, lpMatch().also { it.topMargin = dp(6) })
        selBar.addView(deleteBtn, lpMatch().also { it.topMargin = dp(6) })
        root.addView(selBar, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START).also {
            it.setMargins(dp(18), 0, dp(18), dp(22))
        })
        listSelectionBar = selBar
        listSelectionCount = selCount
        listBundleBtn = bundleBtn
        listAddGroupBtn = addGroupBtn
        listDeleteBtn = deleteBtn
        listRemoveGroupBtn = removeGroupBtn
        listMoveUpBtn = moveUpBtn
        listMoveDownBtn = moveDownBtn

        screenHost.addView(root)
        refreshList()
        // v1.5.7: 보던 스크롤 위치로 복원한다 (잠그면 lockNow 가 0으로 되돌린다)
        // 내용이 다 그려져 높이가 잡힌 뒤(레이아웃 후)에 옮겨야 scrollTo 가 맨 위로 잘라 버리지 않는다
        if (restoreScrollY > 0) {
            scroll.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    if (listScroll !== scroll) {
                        scroll.removeOnLayoutChangeListener(this)
                        return
                    }
                    if (b - t <= 0) return
                    scroll.removeOnLayoutChangeListener(this)
                    scroll.scrollTo(0, restoreScrollY)
                }
            })
        } else {
            scroll.post { if (listScroll === scroll) scroll.scrollTo(0, 0) }
        }
    }

    /** v1.5.7: 목록을 떠나기 전에 보던 스크롤 위치를 Session 에 기억한다 (다른 앱·화면에 다녀와도 그 자리 유지) */
    private fun rememberListScroll() {
        if (currentScreen == SCREEN_LIST) {
            listScroll?.let { Session.listScrollY = it.scrollY }
        }
    }

    private fun chip(text: String, active: Boolean, onClick: () -> Unit): TextView =
        tv(text, 14f, if (active) pal.onAccent else pal.text, active, Gravity.CENTER).apply {
            background = rippleBg(
                rounded(if (active) pal.accent else pal.chip, 18f, if (active) null else pal.border, 1f),
                pal.ripple
            )
            setPadding(dp(14), dp(10), dp(14), dp(10))
            gravity = Gravity.CENTER
            minHeight = dp(44)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    /** v1.3.0: 카테고리 그룹 칩 — 카테고리 칩과 구분되는 강조 테두리·📁 아이콘 (길게 누르면 편집) */
    private fun groupChip(group: TagGroup, active: Boolean, onClick: () -> Unit): TextView =
        tv("📁 ${group.name}", 14f, if (active) pal.onAccent else pal.accent, true, Gravity.CENTER).apply {
            background = rippleBg(
                rounded(if (active) pal.accent else pal.chip, 12f, if (active) null else pal.accent, 1.5f),
                pal.ripple
            )
            setPadding(dp(14), dp(10), dp(14), dp(10))
            gravity = Gravity.CENTER
            minHeight = dp(44)
            contentDescription = getString(R.string.tag_group_chip_desc, group.name)
            isClickable = true
            isFocusable = true
            isLongClickable = true
            setOnClickListener { onClick() }
            setOnLongClickListener {
                clearSelectionState()
                showTagGroupDialog(group)
                true
            }
        }

    /** v1.4.0: 카테고리 칩 — 길게 누르면 선택 모드 시작, 선택 중에는 ✓ 표시와 강조 테두리 */
    private fun tagChip(tag: String, picked: Boolean, active: Boolean, onClick: () -> Unit, onLongClick: () -> Unit): TextView {
        val accentBg = picked || active
        return tv(if (picked) "✓ #$tag" else "#$tag", 14f, if (accentBg) pal.onAccent else pal.text, accentBg, Gravity.CENTER).apply {
            background = rippleBg(
                rounded(
                    if (accentBg) pal.accent else pal.chip,
                    18f,
                    if (picked) pal.onAccent else if (active) null else pal.border,
                    if (picked) 2f else 1f
                ),
                if (accentBg) rippleOnAccent() else pal.ripple
            )
            setPadding(dp(14), dp(10), dp(14), dp(10))
            gravity = Gravity.CENTER
            minHeight = dp(44)
            isClickable = true
            isFocusable = true
            isLongClickable = true
            setOnClickListener { onClick() }
            setOnLongClickListener {
                onLongClick()
                true
            }
        }
    }

    /** v1.3.0: '+ 그룹' — 왼손잡이가 바로 닿는 필터 바 맨 왼쪽의 새 그룹 버튼 (v1.4.1: 제목 입력창 없이 바로 빠른 선택 모드) */
    private fun addGroupChip(): TextView =
        tv(getString(R.string.list_tag_add_group), 14f, pal.accent, true, Gravity.CENTER).apply {
            background = rippleBg(rounded(pal.surface, 14f, pal.accent, 1.5f), pal.ripple)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            gravity = Gravity.CENTER
            minHeight = dp(44)
            isClickable = true
            isFocusable = true
            setOnClickListener { beginQuickGroupPick() }
        }

    /**
     * v1.4.4: 그룹 폴더 안에 보여 주는 왼쪽 정렬 '+ 추가' 알약 버튼.
     * 메모가 있을 때도, 비어 있을 때도 항상 보인다.
     */
    private fun groupAddPill(group: TagGroup): TextView =
        btn(
            getString(R.string.group_add_btn),
            rippleBg(rounded(pal.accent, 16f), rippleOnAccent()),
            pal.onAccent, 16f, 46
        ).apply {
            setPadding(dp(20), 0, dp(20), 0)
            contentDescription = getString(R.string.group_add_pill_desc, group.name)
            setOnClickListener { showGroupAddSheet(group) }
        }

    /**
     * v1.4.4 대화상자용 ScrollView — 내용이 짧으면 내용 높이에 맞추고,
     * 길면 maxHeight 안에서 스크롤한다.
     */
    private class MaxHeightScrollView(context: Context) : ScrollView(context) {
        var maxHeight: Int = 0

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val capped = if (maxHeight > 0) View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST)
            else heightMeasureSpec
            super.onMeasure(widthMeasureSpec, capped)
        }
    }

    /**
     * v1.4.5: 편집기 스크롤뷰 — 제목 맨 위(0, 0)로 되돌린 직후 잠깐 동안은
     * EditText 커서·포커스가 화면을 다시 아래로 끌어내리지 못하게 막는다.
     */
    private class TopGuardScrollView(context: Context) : ScrollView(context) {
        private var guardUntilMs = 0L

        fun guardAutoScroll(durationMs: Long) {
            guardUntilMs = SystemClock.uptimeMillis() + durationMs
        }

        private fun isGuarded(): Boolean = SystemClock.uptimeMillis() < guardUntilMs

        override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean {
            if (isGuarded()) return false
            return super.requestChildRectangleOnScreen(child, rectangle, immediate)
        }

        override fun requestChildFocus(child: View?, focused: View?) {
            // 포커스 기록·처리는 super 가 그대로 하고, 가드 중에는 맨 위를 지킨다
            super.requestChildFocus(child, focused)
            if (isGuarded()) scrollTo(0, 0)
        }
    }

    /** v1.4.5: 글자 입력 메뉴의 붙여넣기(android.R.id.paste / pasteAsPlainText)를 감지하는 EditText */
    @SuppressLint("AppCompatCustomView")
    private class PasteAwareEditText(context: Context) : EditText(context) {
        var onPasteAction: (() -> Unit)? = null

        override fun onTextContextMenuItem(id: Int): Boolean {
            val isPaste = id == android.R.id.paste || id == android.R.id.pasteAsPlainText
            val handled = super.onTextContextMenuItem(id)
            if (isPaste && handled) onPasteAction?.invoke()
            return handled
        }
    }

    private fun refreshList() {
        val host = listCardsHost ?: return
        // v1.5.1: 메모를 끌어 옮기는 중에는 다시 그리지 않는다 (번역 갱신 등이 끌기를 방해하지 않게)
        if (dragActive) return
        cancelPendingCardPress()
        host.removeAllViews()

        val now = System.currentTimeMillis()
        val quickActive = MemoLock.isSessionActive(Session.quickUnlockedUntilMs, now)

        // 잠긴 메모(비밀 메모·개별 비밀번호)의 태그는 빠른 확인(10분) 중이 아니면 필터 칩에도 노출하지 않는다
        val allTags = TagGroups.visibleTags(memos, quickActive)
        if (activeTag != null && activeTag !in allTags) activeTag = null
        if (activeGroupId != null && tagGroups.none { it.id == activeGroupId }) activeGroupId = null
        val activeGroup = tagGroups.firstOrNull { it.id == activeGroupId }
        // v1.4.0: 선택 상태 정리 — 지금 보이지 않는 태그는 선택에서 빠진다 (빠른 확인 만료 등)
        // v1.4.1: 선택이 0개가 되어도 ✕ 취소·뒤로 가기 전까지는 선택 모드를 유지한다 ('+ 그룹'은 0개에서 시작)
        if (selectionMode == SELECT_TAGS) {
            val visibleKeys = allTags.map { it.lowercase(Locale.ROOT) }.toSet()
            selectedTagMap.keys.retainAll(visibleKeys)
            // v1.4.2: 고를 수 있는 카테고리가 하나도 없게 되면 선택 모드를 조용히 끝낸다
            if (allTags.isEmpty()) clearSelectionState()
        }
        val selectingTags = selectionMode == SELECT_TAGS
        val selectingMemos = selectionMode == SELECT_MEMOS
        val tagRow = listTagRow
        if (tagRow != null) {
            tagRow.removeAllViews()
            if (selectingMemos) {
                // v1.4.2: 메모 카드 선택 중에는 필터 바를 잠시 숨긴다
                // (칩을 잘못 눌러 애써 고른 선택이 지워지지 않게)
                listTagScroll?.visibility = View.GONE
            } else {
                // '+ 그룹' 이 항상 왼쪽에 보이도록 필터 바를 항상 보여 준다
                listTagScroll?.visibility = View.VISIBLE
                if (selectingTags) {
                    // v1.4.2: 카테고리 선택 중에는 고를 수 있는 #태그 칩만 바로 보여 준다
                    // (그룹 칩·전체 칩이 앞을 막아 #태그가 화면 밖으로 밀리거나 잘못 눌러 선택이 지워지는 문제 수정)
                    for (t in allTags) {
                        val key = t.lowercase(Locale.ROOT)
                        val c = tagChip(
                            tag = t,
                            picked = selectedTagMap.containsKey(key),
                            active = false,
                            onClick = { toggleTagSelection(t) },
                            onLongClick = {
                                hapticLongPress()
                                toggleTagSelection(t)
                            }
                        )
                        tagRow.addView(c, lpWrap().also { it.setMargins(dp(4), dp(4), dp(4), dp(4)) })
                    }
                } else {
                    val addChip = addGroupChip()
                    addChip.setOnClickListener {
                        // v1.4.2: 이미 선택 중일 때 '+ 그룹'을 다시 눌러도 선택이 지워지지 않게 한다
                        if (selectionMode == null) beginQuickGroupPick()
                    }
                    tagRow.addView(addChip, lpWrap().also { it.setMargins(dp(4), dp(4), dp(4), dp(4)) })
                    if (allTags.isNotEmpty() || tagGroups.isNotEmpty()) {
                        val allChip = chip(getString(R.string.list_tag_all), activeTag == null && activeGroupId == null) {
                            activeTag = null
                            activeGroupId = null
                            refreshList()
                        }
                        tagRow.addView(allChip, lpWrap().also { it.setMargins(dp(4), dp(4), dp(4), dp(4)) })
                        for (g in tagGroups) {
                            val c = groupChip(g, activeGroupId == g.id) {
                                activeGroupId = if (activeGroupId == g.id) null else g.id
                                activeTag = null
                                refreshList()
                            }
                            tagRow.addView(c, lpWrap().also { it.setMargins(dp(4), dp(4), dp(4), dp(4)) })
                        }
                        for (t in allTags) {
                            // v1.4.0: 길게 누르면 카테고리 선택 모드 — 그 다음부터는 탭으로 여러 개를 켜고 끈다
                            val c = tagChip(
                                tag = t,
                                picked = false,
                                active = activeTag == t,
                                onClick = {
                                    activeTag = if (activeTag == t) null else t
                                    activeGroupId = null
                                    refreshList()
                                },
                                onLongClick = {
                                    hapticLongPress()
                                    enterTagSelection(t)
                                }
                            )
                            tagRow.addView(c, lpWrap().also { it.setMargins(dp(4), dp(4), dp(4), dp(4)) })
                        }
                    }
                }
            }
        }

        val q = searchQuery.trim()
        // v1.4.3: 📁 그룹 필터는 잠긴 메모(비밀 메모·개별 비밀번호)도 포함한다 (카드에는 제목·🔒·날짜만 표시).
        // 검색어가 있으면 그룹에 든 메모까지 전체에서 찾는다. 검색어가 없을 때 기본 '전체' 목록에는
        // 어느 그룹에도 안 들어간 메모만 보인다 (그룹에 넣은 메모는 그 📁 그룹 안에서만).
        val filteredBase = TagGroups.filter(memos, activeTag, activeGroup, q, quickActive, tagGroups)
        // v1.5.1: 사용자가 끌어서 정한 순서 적용 (없으면 기존 📌 고정 → 저장 시각 최신순, 새 메모는 맨 위)
        val filtered = MemoOrder.applyOrder(filteredBase, memoOrder)
        currentVisibleMemos = filtered

        // v1.4.0: 선택한 메모 중 지금 목록에 보이지 않는 것은 선택에서 빠진다
        if (selectionMode == SELECT_MEMOS) {
            val visibleIds = filtered.map { it.id }.toSet()
            selectedMemoIds.retainAll(visibleIds)
        }

        // v1.5.0: 잠기지 않은 메모 중 번역이 필요한 것만 온디바이스로 준비 (잠긴·비밀 메모는 제외)
        if (prefs.autoTranslate) {
            val targetLang = currentTargetLang()
            for (m in filtered) {
                if (m.isLocked) continue
                if (TranslationPolicy.shouldAutoTranslate(m, true, targetLang)) translator.requestMemo(m, targetLang)
            }
        }
        renderTranslationStatus()

        listCountLabel?.text = when {
            memos.isEmpty() -> ""
            quickActive -> getString(
                R.string.list_count_with_quick,
                filtered.size,
                MemoLock.sessionRemainingMinutes(Session.quickUnlockedUntilMs, now)
            )
            else -> getString(R.string.list_count, filtered.size)
        }
        updateQuickPill()
        updateDragLockPill()
        scheduleQuickTick(quickActive, now)
        updateSelectionBar()

        // v1.4.4: 그룹 폴더 안이면 왼쪽 정렬 '+ 추가' 알약 버튼 — 메모가 있어도 없어도 항상 보인다
        if (activeGroup != null && selectionMode == null) {
            host.addView(
                groupAddPill(activeGroup),
                LinearLayout.LayoutParams(WRAP, dp(46)).also { it.bottomMargin = dp(10) }
            )
        }

        if (filtered.isEmpty()) {
            val msg = when {
                memos.isEmpty() && q.isEmpty() && activeTag == null && activeGroup == null -> getString(R.string.list_empty)
                // v1.4.3: 검색어가 없을 때 그룹에 메모가 진짜 없으면 '검색 결과가 없습니다'가 아니라 그룹 전용 안내
                q.isEmpty() && activeGroup != null -> getString(R.string.group_empty_hint)
                // v1.4.3: 모든 메모가 그룹에 들어가 '전체' 목록이 비었을 때
                q.isEmpty() && activeTag == null && tagGroups.isNotEmpty() -> getString(R.string.list_root_all_grouped)
                else -> getString(R.string.list_no_results)
            }
            val emptyView = tv(msg, 17f, pal.textSecondary, false, Gravity.CENTER).apply { setLineSpacing(0f, 1.3f) }
            host.addView(emptyView, lpMatch().also { it.topMargin = dp(if (activeGroup != null) 24 else 80) })
            return
        }
        for (m in filtered) {
            host.addView(buildCard(m), lpMatch().also { it.bottomMargin = dp(10) })
        }
    }

    // ---------------------------------------------------------------- quick multi-select bundle (v1.4.0)

    private fun hapticLongPress() {
        try {
            rootFrame.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        } catch (_: Throwable) {
        }
    }

    private fun hapticConfirm() {
        try {
            rootFrame.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        } catch (_: Throwable) {
        }
    }

    /** 선택 상태만 비운다 (화면 갱신은 호출한 쪽에서) */
    private fun clearSelectionState() {
        selectionMode = null
        selectedTagMap.clear()
        selectedMemoIds.clear()
    }

    /** ✕ 취소 · 뒤로 가기: 선택을 끝내고 목록을 다시 그린다 */
    private fun exitSelectionMode() {
        clearSelectionState()
        if (currentScreen == SCREEN_LIST && Session.unlocked) refreshList()
    }

    private fun enterTagSelection(tag: String) {
        val n = TagGroups.normalizeTag(tag)
        if (n.isEmpty()) return
        selectionMode = SELECT_TAGS
        selectedTagMap.clear()
        selectedMemoIds.clear()
        selectedTagMap[n.lowercase(Locale.ROOT)] = n
        if (currentScreen == SCREEN_LIST) refreshList()
    }

    private fun toggleTagSelection(tag: String) {
        val n = TagGroups.normalizeTag(tag)
        if (n.isEmpty()) return
        val key = n.lowercase(Locale.ROOT)
        if (selectedTagMap.containsKey(key)) selectedTagMap.remove(key) else selectedTagMap[key] = n
        if (currentScreen == SCREEN_LIST) refreshList()
    }

    private fun enterMemoSelection(id: String) {
        selectionMode = SELECT_MEMOS
        selectedTagMap.clear()
        selectedMemoIds.clear()
        selectedMemoIds.add(id)
        if (currentScreen == SCREEN_LIST) refreshList()
    }

    private fun toggleMemoSelection(id: String) {
        if (!selectedMemoIds.add(id)) selectedMemoIds.remove(id)
        if (currentScreen == SCREEN_LIST) refreshList()
    }

    /**
     * v1.4.1: '+ 그룹' · '+ 새 그룹' — 제목 입력창 없이 바로 빠른 선택 모드로 들어간다.
     * 보이는 카테고리가 있으면 카테고리 칩 선택, 없으면 메모 카드 선택 (0개에서 시작 → 안내 배너·선택 막대가 바로 보인다).
     * 묶을 항목이 하나도 없으면 안내만 띄운다.
     */
    private fun beginQuickGroupPick() {
        val visibleTags = TagGroups.visibleTags(memos, isQuickUnlocked())
        val mode = QuickGroups.defaultPickMode(visibleTags.size, memos.size)
        if (mode == QuickPickMode.NONE) {
            clearSelectionState()
            showToast(R.string.quick_no_items)
            if (currentScreen == SCREEN_LIST && Session.unlocked) refreshList()
            return
        }
        selectionMode = if (mode == QuickPickMode.TAGS) SELECT_TAGS else SELECT_MEMOS
        selectedTagMap.clear()
        selectedMemoIds.clear()
        if (mode == QuickPickMode.MEMOS) {
            // 메모 카드 선택은 지금 보이는 카드만 고를 수 있으므로 걸러 보기 필터를 풀어 모든 메모를 보여 준다
            activeTag = null
            activeGroupId = null
        }
        if (currentScreen == SCREEN_LIST && Session.unlocked) refreshList()
    }

    /** 목록 왼쪽 아래 떠 있는 선택 막대: 개수 표시 · 2개 이상일 때만 [그룹으로 묶기] 활성화 · ✕ 취소 */
    private fun updateSelectionBar() {
        val bar = listSelectionBar ?: return
        val newBtn = listNewBtn
        val hint = listSelectionHint
        val mode = selectionMode
        if (mode == null) {
            if (hint != null && hint.visibility != View.GONE) hint.visibility = View.GONE
            listMoveUpBtn?.visibility = View.GONE
            listMoveDownBtn?.visibility = View.GONE
            if (bar.visibility == View.VISIBLE) {
                bar.animate().cancel()
                bar.animate().alpha(0f).translationY(dp(12).toFloat()).setDuration(130).withEndAction {
                    if (selectionMode == null) bar.visibility = View.GONE
                }.start()
            }
            if (newBtn != null && newBtn.visibility != View.VISIBLE) {
                newBtn.animate().cancel()
                newBtn.alpha = 0f
                newBtn.visibility = View.VISIBLE
                newBtn.animate().alpha(1f).setDuration(130).start()
            }
            return
        }
        val count = if (mode == SELECT_TAGS) selectedTagMap.size else selectedMemoIds.size
        val canAddToGroup = QuickGroups.canAddToExistingGroup(count, tagGroups.size)
        // v1.4.1: 2개 미만일 때는 한 줄 힌트 배너를 보여 주고, 2개 이상 고르면 숨긴다
        // v1.4.2: 모드에 맞는 문구로 바꿔 준다 (카테고리 칩 선택 vs 메모 카드 선택)
        // v1.4.4: 1개만 골랐고 기존 그룹이 있으면 '➕ 그룹에 추가'로 바로 넣을 수 있다고 알려 준다
        if (hint != null) {
            hint.text = if (canAddToGroup && count < QuickGroups.MIN_SELECTION) getString(R.string.quick_select_hint_one)
            else getString(if (mode == SELECT_TAGS) R.string.quick_select_hint_tags else R.string.quick_select_hint)
            hint.visibility = if (count < QuickGroups.MIN_SELECTION) View.VISIBLE else View.GONE
        }
        listSelectionCount?.text = getString(R.string.quick_select_count, count)
        val can = QuickGroups.canBundle(count)
        // v1.4.4: 기존 그룹이 1개 이상이고 1개 이상 선택했을 때만 '➕ 그룹에 추가' 버튼이 보인다
        listAddGroupBtn?.let { b ->
            b.visibility = if (canAddToGroup) View.VISIBLE else View.GONE
            b.isEnabled = canAddToGroup
            b.isClickable = canAddToGroup
        }
        // v1.4.7: '🗑 삭제' — 메모 카드 선택 중에만 보이고, 1개 이상 고르면 빨간색으로 활성화.
        // 카테고리 칩 선택(SELECT_TAGS)에서는 절대 보이지 않는다.
        listDeleteBtn?.let { b ->
            val showDelete = mode == SELECT_MEMOS
            val canDelete = showDelete && count >= 1
            b.visibility = if (showDelete) View.VISIBLE else View.GONE
            b.isEnabled = canDelete
            b.isClickable = canDelete
            b.alpha = if (canDelete) 1f else 0.4f
            b.background = rippleBg(
                rounded(if (canDelete) pal.danger else pal.chip, 14f, if (canDelete) null else pal.border, 1f),
                if (canDelete) rippleOnAccent() else pal.ripple
            )
            b.setTextColor(if (canDelete) pal.onAccent else pal.textTertiary)
        }
        // v1.5.6: '그룹에서 빼기' — 그룹 폴더 안에서 메모를 1개 이상 골랐을 때만 보인다
        listRemoveGroupBtn?.let { b ->
            val showRemove = mode == SELECT_MEMOS && activeGroupId != null && count >= 1
            b.visibility = if (showRemove) View.VISIBLE else View.GONE
            b.isEnabled = showRemove
            b.isClickable = showRemove
            b.alpha = if (showRemove) 1f else 0.4f
        }
        listBundleBtn?.let { b ->
            b.isEnabled = can
            b.isClickable = can
            b.alpha = if (can) 1f else 0.4f
            b.background = rippleBg(
                rounded(if (can) pal.accent else pal.chip, 14f, if (can) null else pal.border, 1f),
                if (can) rippleOnAccent() else pal.ripple
            )
            b.setTextColor(if (can) pal.onAccent else pal.textTertiary)
        }
        // v1.5.1: 메모를 1개만 고르고 '전체' 또는 📁 그룹 폴더(2개 이상)를 보고 있을 때만 ↑ ↓ 버튼 표시
        val canReorder = mode == SELECT_MEMOS && canReorderInCurrentView()
        val selectedIndex = if (canReorder) {
            val id = selectedMemoIds.firstOrNull()
            currentVisibleMemos.indexOfFirst { it.id == id }
        } else -1
        listMoveUpBtn?.let { b ->
            val canUp = canReorder && selectedIndex > 0
            b.visibility = if (canReorder) View.VISIBLE else View.GONE
            b.isEnabled = canUp
            b.isClickable = canUp
            b.alpha = if (canUp) 1f else 0.35f
        }
        listMoveDownBtn?.let { b ->
            val canDown = canReorder && selectedIndex >= 0 && selectedIndex < currentVisibleMemos.lastIndex
            b.visibility = if (canReorder) View.VISIBLE else View.GONE
            b.isEnabled = canDown
            b.isClickable = canDown
            b.alpha = if (canDown) 1f else 0.35f
        }
        if (newBtn != null) newBtn.visibility = View.GONE
        if (bar.visibility != View.VISIBLE) {
            bar.animate().cancel()
            bar.alpha = 0f
            bar.translationY = dp(14).toFloat()
            bar.visibility = View.VISIBLE
            bar.animate().alpha(1f).translationY(0f).setDuration(170).start()
        }
    }

    private fun onBundleClick() {
        when (selectionMode) {
            SELECT_TAGS -> bundleSelectedTags()
            SELECT_MEMOS -> bundleSelectedMemos()
        }
    }

    // ---------------------------------------------------------------- v1.5.1 메모 순서 옮기기 (드래그 · ↑↓)

    /** 사용자 지정 순서를 암호화 금고(vault/memo_order.enc)에 비동기로 저장 */
    private fun persistMemoOrderAsync(order: List<String>) {
        val snapshot = order.toList()
        worker.execute {
            try {
                vault.saveMemoOrder(snapshot)
            } catch (_: Throwable) {
            }
        }
    }

    /** 메모가 지워진 뒤 순서 목록에서 그 ID 를 정리하고, 달라졌으면 저장한다 */
    private fun pruneMemoOrderAfterRemoval() {
        val next = MemoOrder.prune(memoOrder, memos.map { it.id })
        if (next != memoOrder) {
            memoOrder = next
            persistMemoOrderAsync(next)
        }
    }

    /** 지금 화면(전체 또는 📁 그룹 폴더 · 검색/태그 필터 없음)에서 ↑↓ 순서 이동이 가능한가 */
    private fun canReorderInCurrentView(): Boolean {
        if (selectionMode != SELECT_MEMOS) return false
        if (selectedMemoIds.size != 1) return false
        if (searchQuery.isNotBlank() || activeTag != null) return false
        if (currentVisibleMemos.size < 2) return false
        val id = selectedMemoIds.firstOrNull() ?: return false
        return currentVisibleMemos.any { it.id == id }
    }

    /** 선택 막대의 ↑ / ↓ — 고른 메모 1개를 보이는 목록 안에서 한 칸씩 옮기고 바로 저장 */
    private fun onMoveSelectedClick(up: Boolean) {
        if (!canReorderInCurrentView()) return
        val id = selectedMemoIds.firstOrNull() ?: return
        val visibleIds = currentVisibleMemos.map { it.id }
        val fullOrder = MemoOrder.canonicalFullOrder(memos, memoOrder)
        val next = if (up) MemoOrder.moveUpInSubset(fullOrder, visibleIds, id)
        else MemoOrder.moveDownInSubset(fullOrder, visibleIds, id)
        if (next == fullOrder) return
        memoOrder = next
        persistMemoOrderAsync(next)
        hapticConfirm()
        val keepScroll = listScroll?.scrollY ?: 0
        refreshList()
        listScroll?.post { listScroll?.scrollTo(0, keepScroll) }
    }

    private fun cancelCardPressTimer() {
        cardPressRunnable?.let { main.removeCallbacks(it) }
        cardPressRunnable = null
    }

    private fun clearCardPressFields() {
        cardPressView = null
        cardPressCard = null
        cardPressMemoId = null
        cardPressArmed = false
    }

    private fun clearCardPressAll() {
        cancelCardPressTimer()
        clearCardPressFields()
    }

    /** 목록을 다시 그리기 전에 진행 중이 아닌 길게 누르기 예약만 조용히 정리 */
    private fun cancelPendingCardPress() {
        if (dragActive) return
        val card = cardPressCard
        val wasArmed = cardPressArmed
        clearCardPressAll()
        if (wasArmed) unliftCard(card)
    }

    private fun liftCardForPress(card: View) {
        card.animate().cancel()
        card.animate().scaleX(1.02f).scaleY(1.02f).translationZ(dp(4).toFloat()).setDuration(90).start()
    }

    private fun unliftCard(card: View?) {
        if (card == null) return
        card.animate().cancel()
        card.animate().scaleX(1f).scaleY(1f).translationZ(0f).setDuration(90).start()
    }

    /**
     * 카드(또는 📌 버튼) 터치:
     * - 짧게 탭 → View 의 OnClickListener 그대로 (메모 열기 / 선택 토글)
     * - 길게 누르기 → 살짝 들리고 진동. 손을 떼면 기존 멀티 선택(길게 눌러 선택)
     * - 길게 누른 채 손가락을 위/아래로 touchSlop 넘게 움직이면 → 바로 드래그 순서 이동
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun cardGestureListener(card: View, memoId: String): View.OnTouchListener {
        return View.OnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (dragActive) return@OnTouchListener true
                    cancelCardPressTimer()
                    cardPressView = v
                    cardPressCard = card
                    cardPressMemoId = memoId
                    cardPressDownRawX = ev.rawX
                    cardPressDownRawY = ev.rawY
                    cardPressArmed = false
                    val r = Runnable {
                        if (cardPressView === v && cardPressMemoId == memoId && !dragActive) {
                            cardPressArmed = true
                            hapticLongPress()
                            v.isPressed = false
                            liftCardForPress(card)
                            card.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                    }
                    cardPressRunnable = r
                    main.postDelayed(r, ViewConfiguration.getLongPressTimeout().toLong())
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    // v1.5.2: 끌기가 시작되면 startCardDrag 가 길게 누르기 필드를 비우므로(cardPressView=null)
                    // cardPressView 검사보다 먼저 '이 카드의 드래그'인지 확인한다.
                    // 예전에는 다음 MOVE 가 첫 줄에서 return false → 손가락을 따라오지 않았다.
                    if (dragActive) {
                        if (dragCard === card) {
                            updateCardDrag(ev.rawY)
                            return@OnTouchListener true
                        }
                        return@OnTouchListener false
                    }
                    if (cardPressView !== v || cardPressMemoId != memoId) return@OnTouchListener false
                    if (cardPressArmed) {
                        val dx = abs(ev.rawX - cardPressDownRawX)
                        val dy = abs(ev.rawY - cardPressDownRawY)
                        // v1.5.6: 순서 잠금 중에는 길게 눌러도 끌기로 넘어가지 않는다 (길게 눌러 여러 개 선택은 손을 뗄 때 그대로 동작)
                        if (DragLockPolicy.canDragFromLongPress(prefs.dragReorderLocked) && dy > cardTouchSlop && dy >= dx * 0.75f) {
                            startCardDrag(card, memoId, cardPressDownRawY)
                            if (dragActive && dragCard === card) updateCardDrag(ev.rawY)
                        }
                        return@OnTouchListener true
                    }
                    if (abs(ev.rawY - cardPressDownRawY) > cardTouchSlop || abs(ev.rawX - cardPressDownRawX) > cardTouchSlop) {
                        // 길게 누르기 전에 손가락이 움직이면 스크롤로 넘긴다
                        clearCardPressAll()
                    }
                    false
                }
                MotionEvent.ACTION_UP -> {
                    if (dragActive) {
                        if (dragCard === card) finishCardDrag(cancelled = false)
                        return@OnTouchListener true
                    }
                    if (cardPressView === v && cardPressArmed && cardPressMemoId == memoId) {
                        val id = memoId
                        clearCardPressAll()
                        v.isPressed = false
                        unliftCard(card)
                        // 길게 눌렀다가 끌지 않고 손을 뗌 → 예전처럼 멀티 선택 모드
                        if (selectionMode == SELECT_MEMOS) toggleMemoSelection(id) else enterMemoSelection(id)
                        return@OnTouchListener true
                    }
                    clearCardPressAll()
                    false
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragActive) {
                        if (dragCard === card) finishCardDrag(cancelled = true)
                        return@OnTouchListener true
                    }
                    if (cardPressView === v) {
                        val wasArmed = cardPressArmed
                        clearCardPressAll()
                        if (wasArmed) unliftCard(card)
                    }
                    false
                }
                else -> false
            }
        }
    }

    /** 카드 오른쪽의 ⠿ 손잡이(v1.5.3): 누르는 즉시 끌어서 순서를 옮긴다 (40×44dp 터치 영역) */
    @SuppressLint("ClickableViewAccessibility")
    private fun dragHandleListener(card: View, memoId: String): View.OnTouchListener {
        return View.OnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (dragActive) return@OnTouchListener true
                    clearCardPressAll()
                    hapticLongPress()
                    startCardDrag(card, memoId, ev.rawY)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    // v1.5.2: 지금 끌고 있는 카드일 때만 반응한다 (다른 카드의 이벤트로 끌기가 시작·종료되지 않게)
                    if (dragActive && dragCard === card) {
                        updateCardDrag(ev.rawY)
                        true
                    } else false
                }
                MotionEvent.ACTION_UP -> {
                    if (dragActive && dragCard === card) {
                        finishCardDrag(cancelled = false)
                        true
                    } else false
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragActive && dragCard === card) {
                        finishCardDrag(cancelled = true)
                        true
                    } else false
                }
                else -> false
            }
        }
    }

    private fun topMarginOf(v: View): Int =
        (v.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin ?: 0

    private fun bottomMarginOf(v: View): Int =
        (v.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0

    private fun startCardDrag(card: View, memoId: String, downRawY: Float) {
        try {
            if (dragActive) return
            // v1.5.6: 순서 잠금 중에는 ⠿ 손잡이·길게 눌러 끌기 모두 드래그를 시작하지 않는다
            if (!DragLockPolicy.canStartDrag(prefs.dragReorderLocked)) return
            val host = listCardsHost ?: return
            val scroll = listScroll ?: return
            val views = ArrayList<View>()
            val ids = ArrayList<String>()
            val tags = ArrayList<String?>()
            for (i in 0 until host.childCount) {
                val c = host.getChildAt(i)
                val id = c.tag as? String
                tags.add(id)
                if (DragReorder.isCardTag(id)) {
                    views.add(c)
                    ids.add(id!!)
                }
            }
            val idx = views.indexOf(card)
            // v1.5.2: host 자식 위치가 아니라 '카드 인덱스' — 앞의 헤더·추가 알약 같은 비카드 자식은 세지 않는다
            if (idx < 0 || idx != DragReorder.cardIndexOf(tags, memoId)) return
            cancelPendingCardPress()
            // 길게 누르다 끌기로 넘어가면 멀티 선택은 취소하고 순서 이동만 한다
            if (selectionMode != null) {
                clearSelectionState()
                updateSelectionBar()
            }
            dragActive = true
            dragCard = card
            dragHost = host
            dragScroll = scroll
            dragViews = views
            dragIndex = idx
            dragStartIndex = idx
            dragStartVisibleIds = ids.toList()
            dragFullOrder = MemoOrder.canonicalFullOrder(memos, memoOrder)
            val loc = IntArray(2)
            host.getLocationOnScreen(loc)
            dragTouchOffset = downRawY - (loc[1] + card.top)
            dragLastRawY = downRawY
            card.animate().cancel()
            card.scaleX = 1.02f
            card.scaleY = 1.02f
            card.alpha = 0.97f
            card.elevation = dp(10).toFloat()
            card.translationZ = 0f
            card.translationY = 0f
            card.parent?.requestDisallowInterceptTouchEvent(true)
            startDragAutoScroll()
        } catch (_: Throwable) {
            // v1.5.2: 끌기를 시작하다 예상 못 한 오류가 나도 앱을 죽이지 않고 조용히 되돌린다
            cancelCardDrag()
        }
    }

    /**
     * v1.5.2: 드래그 중에는 자식 뷰를 **절대 떼었다 붙이지 않는다**(터치 타깃 유지 → ACTION_CANCEL 재귀 없음).
     * 끌고 있는 카드만 손가락을 따라 translationY 로 움직이고, 목표 슬롯([dragIndex])만 순수 함수로 계산한다.
     */
    private fun updateCardDrag(rawY: Float) {
        if (!dragActive) return
        try {
            dragLastRawY = rawY
            val card = dragCard ?: return
            val host = dragHost ?: return
            if (dragViews.isEmpty()) return
            // 레이아웃·스크롤이 아직 반영되기 전이면 다음(auto-scroll tick·다음 MOVE)에 다시 계산
            if (host.isLayoutRequested || card.isLayoutRequested) return
            val loc = IntArray(2)
            host.getLocationOnScreen(loc)
            val desiredTop = rawY - dragTouchOffset - loc[1]
            card.translationY = desiredTop - card.top
            val myCenter = card.top + card.translationY + card.height / 2f
            val tops = ArrayList<Int>(dragViews.size)
            val heights = ArrayList<Int>(dragViews.size)
            for (v in dragViews) {
                tops.add(v.top)
                heights.add(v.height)
            }
            val target = DragReorder.targetIndex(myCenter, DragReorder.slotCenters(tops, heights), dragIndex)
            if (target >= 0 && target != dragIndex) {
                dragIndex = target
                applyDragShifts()
            }
        } catch (_: Throwable) {
            // v1.5.2: 예상 못 한 오류가 나도 앱을 죽이지 않고 끌기만 조용히 취소한다
            cancelCardDrag()
        }
    }

    /** v1.5.2: 끼어든 형제 카드들만 translationY 로 한 슬롯씩 비켜준다 (자식 순서·attach 상태는 그대로) */
    private fun applyDragShifts() {
        try {
            val card = dragCard ?: return
            val pitch = (card.height + bottomMarginOf(card) + topMarginOf(card)).toFloat()
            val from = dragStartIndex
            val to = dragIndex
            for (j in dragViews.indices) {
                val v = dragViews[j]
                if (v === card) continue
                v.translationY = DragReorder.shiftSlots(j, from, to) * pitch
            }
        } catch (_: Throwable) {
            cancelCardDrag()
        }
    }

    private fun startDragAutoScroll() {
        stopDragAutoScroll()
        val r = object : Runnable {
            override fun run() {
                if (!dragActive) {
                    dragAutoScroll = null
                    return
                }
                try {
                    val scroll = dragScroll
                    val y = dragLastRawY
                    if (scroll != null) {
                        val loc = IntArray(2)
                        scroll.getLocationOnScreen(loc)
                        val top = loc[1].toFloat()
                        val bottom = top + scroll.height
                        val edge = dp(78).toFloat()
                        var dy = 0
                        if (y < top + edge) {
                            val f = ((top + edge - y) / edge).coerceIn(0f, 1.5f)
                            dy = -(dp(2) + (f * dp(12)).toInt())
                        } else if (y > bottom - edge) {
                            val f = ((y - (bottom - edge)) / edge).coerceIn(0f, 1.5f)
                            dy = dp(2) + (f * dp(12)).toInt()
                        }
                        if (dy != 0) scroll.scrollBy(0, dy)
                    }
                    updateCardDrag(y)
                } catch (_: Throwable) {
                    cancelCardDrag()
                    return
                }
                if (dragActive) main.postDelayed(this, 16)
            }
        }
        dragAutoScroll = r
        main.postDelayed(r, 16)
    }

    private fun stopDragAutoScroll() {
        dragAutoScroll?.let { main.removeCallbacks(it) }
        dragAutoScroll = null
    }

    /**
     * v1.5.2: 드래그 종료 — 드래그 중에는 자식 순서를 건드리지 않았으므로,
     * 시작 인덱스([dragStartIndex]) → 목표 슬롯([dragIndex]) 로 최종 순서를 여기서 한 번만 계산하고
     * `refreshList()` 로 화면을 다시 그려 반영한다. 어떤 경로로 불려도 예외를 밖으로 던지지 않는다.
     */
    private fun finishCardDrag(cancelled: Boolean) {
        val wasActive = dragActive
        val card = dragCard
        val host = dragHost
        val scroll = dragScroll
        val views = dragViews
        val startIds = dragStartVisibleIds
        val fullOrder = dragFullOrder
        val from = dragStartIndex
        val to = dragIndex
        try {
            stopDragAutoScroll()
            for (v in views) {
                try {
                    v.animate().cancel()
                    v.translationY = 0f
                } catch (_: Throwable) {
                }
            }
            if (card != null) {
                card.animate().cancel()
                card.scaleX = 1f
                card.scaleY = 1f
                card.alpha = 1f
                card.elevation = 0f
                card.translationZ = 0f
                card.translationY = 0f
            }
            card?.parent?.requestDisallowInterceptTouchEvent(false)
            host?.requestDisallowInterceptTouchEvent(false)
        } catch (_: Throwable) {
        }
        dragActive = false
        dragCard = null
        dragHost = null
        dragScroll = null
        dragViews = ArrayList()
        dragIndex = -1
        dragStartIndex = -1
        dragStartVisibleIds = emptyList()
        dragFullOrder = emptyList()
        clearCardPressAll()
        if (!wasActive) return
        if (!cancelled && views.isNotEmpty() && from in views.indices && to in views.indices && from != to) {
            try {
                val nextFull = DragReorder.applyVisibleMove(fullOrder, startIds, from, to)
                if (nextFull != fullOrder && nextFull.isNotEmpty()) {
                    memoOrder = nextFull
                    persistMemoOrderAsync(nextFull)
                    hapticConfirm()
                }
            } catch (_: Throwable) {
            }
        }
        try {
            if (currentScreen == SCREEN_LIST && Session.unlocked) {
                val keepScroll = scroll?.scrollY ?: 0
                refreshList()
                scroll?.post { try { scroll.scrollTo(0, keepScroll) } catch (_: Throwable) {} }
            }
        } catch (_: Throwable) {
        }
    }

    /** v1.5.2: 드래그 도중 예상 못 한 오류가 나면 앱을 죽이지 않고 조용히 원래대로 되돌린다 */
    private fun cancelCardDrag() {
        try {
            finishCardDrag(cancelled = true)
        } catch (_: Throwable) {
            abortCardGestureSilently()
        }
    }

    /** 화면을 새로 만들거나 잠글 때 남아 있는 끌기/길게 누르기 상태를 흔적 없이 정리 */
    private fun abortCardGestureSilently() {
        stopDragAutoScroll()
        for (v in dragViews) {
            try {
                v.animate().cancel()
                v.translationY = 0f
            } catch (_: Throwable) {
            }
        }
        dragActive = false
        dragCard = null
        dragHost = null
        dragScroll = null
        dragViews = ArrayList()
        dragIndex = -1
        dragStartIndex = -1
        dragStartVisibleIds = emptyList()
        dragFullOrder = emptyList()
        clearCardPressAll()
    }

    // ---------------------------------------------------------------- v1.5.6 그룹에서 빼기 · 그룹 memoIds 정리

    /**
     * v1.5.6: 그룹 폴더 안에서 선택 막대 '그룹에서 빼기'를 누르면 고른 메모를 이 그룹에서만 뺀다.
     * - 지금 그룹에 들어 있는 메모 ID 를 memoIds 로 고정한 뒤 고른 ID 만 지우고, 그룹 태그도 비운다
     *   (옛 태그 기반 그룹이었어도 뺀 메모가 태그가 겹친다는 이유로 다시 들어오지 않는다).
     * - 뺀 메모 자체와 다른 그룹은 건드리지 않는다 — 다른 그룹에 남거나 '전체' 목록으로 돌아간다.
     */
    private fun onRemoveFromGroupClick() {
        if (selectionMode != SELECT_MEMOS) return
        val gid = activeGroupId ?: return
        val g = tagGroups.firstOrNull { it.id == gid } ?: return
        val ids = selectedMemoIds.toList()
        if (ids.isEmpty()) return
        val all = memos.toList()
        val before = TagGroups.memberIds(g, all).toHashSet()
        val removedCount = ids.count { it in before }
        if (removedCount == 0) {
            showToast(R.string.group_remove_none)
            return
        }
        val updated = QuickGroups.removeMemosFromGroup(g, all, ids)
        val next = tagGroups.map { if (it.id == g.id) updated else it }
        hapticConfirm()
        clearSelectionState()
        if (currentScreen == SCREEN_LIST) refreshList()
        commitTagGroups(next) {
            if (currentScreen == SCREEN_LIST) refreshList()
            showSnackbar(getString(R.string.group_remove_done_msg, updated.name, removedCount), null, null)
        }
    }

    /** v1.5.6: 메모가 영구 삭제되면 모든 그룹의 memoIds 에서 그 ID 를 정리해 저장한다 */
    private fun pruneGroupMemoIdsAfterRemoval(removedIds: Collection<String>) {
        if (removedIds.isEmpty() || tagGroups.isEmpty()) return
        val current = tagGroups.toList()
        val next = TagGroups.pruneMemoIds(current, removedIds)
        if (next == current) return
        tagGroups.clear()
        tagGroups.addAll(next)
        worker.execute {
            try {
                vault.saveTagGroups(next)
            } catch (_: Throwable) {
            }
        }
    }

    // ---------------------------------------------------------------- v1.4.7 목록에서 선택한 메모 삭제

    /** v1.4.7: 선택 막대 '🗑 삭제' — 메모 카드를 고른 상태(SELECT_MEMOS)에서만 동작한다 */
    private fun onDeleteSelectedClick() {
        if (selectionMode != SELECT_MEMOS) return
        val plan = MemoDelete.plan(memos, selectedMemoIds)
        if (plan.isEmpty) {
            showToast(R.string.delete_selected_none)
            return
        }
        confirmDeleteSelected(plan)
    }

    /**
     * v1.4.7: 한 번 더 확인하는 대화상자 — 개수와 (있으면) '잠긴 메모 M개 포함'만 알려 준다.
     * 본문·사진·설명·숨은 태그는 절대 표시하지 않는다.
     */
    private fun confirmDeleteSelected(plan: MemoDeletePlan) {
        val msg = buildString {
            append(getString(R.string.delete_selected_message, plan.deleteCount))
            if (plan.hasLocked) {
                append("\n").append(getString(R.string.delete_selected_locked, plan.lockedCount))
            }
            append("\n").append(getString(R.string.delete_selected_warning))
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.delete_selected_title)
            .setMessage(msg)
            .setPositiveButton(R.string.delete_dialog_confirm, null)
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.setOnShowListener {
            val pos = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            pos.setTextColor(pal.danger)
            pos.setOnClickListener {
                try {
                    dlg.dismiss()
                } catch (_: Throwable) {
                }
                deleteSelectedNow(plan)
            }
        }
        dlg.show()
        track(dlg)
    }

    /**
     * v1.4.7: 고른 메모와 그 암호화 사진 파일을 저장소의 기존 삭제 경로(vault.deleteMemo/deletePhoto)로 지운다.
     * 선택 모드를 바로 끝내고, 지운 뒤 목록·그룹 개수를 다시 그리며 '메모 N개 삭제됨'을 알린다.
     * 고르지 않은 메모와 태그 그룹(폴더)은 그대로 둔다.
     */
    private fun deleteSelectedNow(plan: MemoDeletePlan) {
        val ids = plan.targetIds.toList()
        val photoIds = plan.photoIds.toList()
        val count = plan.deleteCount
        hapticConfirm()
        clearSelectionState()
        if (currentScreen == SCREEN_LIST) refreshList()
        worker.execute {
            var error: String? = null
            try {
                for (id in ids) vault.deleteMemo(id)
                for (p in photoIds) vault.deletePhoto(p)
            } catch (e: Throwable) {
                error = e.message ?: e.javaClass.simpleName
            }
            main.post {
                if (!Session.unlocked) return@post
                val err = error
                if (err != null) {
                    if (currentScreen == SCREEN_LIST) refreshList()
                    showAlertText(getString(R.string.delete_selected_failed, err))
                    return@post
                }
                for (p in photoIds) thumbCache.remove(p)
                memos.removeAll { ids.contains(it.id) }
                // v1.5.1: 지워진 메모 ID 를 사용자 지정 순서에서도 정리
                pruneMemoOrderAfterRemoval()
                // v1.5.6: 지워진 메모 ID 를 그룹 memoIds 에서도 정리
                pruneGroupMemoIdsAfterRemoval(ids)
                if (currentScreen == SCREEN_LIST) refreshList()
                showToast(getString(R.string.delete_selected_done, count))
            }
        }
    }

    /** 카테고리 칩 2개 이상 선택 → 입력 없이 스마트 이름으로 그룹 생성 + 바로 그 그룹 필터 적용 */
    private fun bundleSelectedTags() {
        val tags = selectedTagMap.values.toList()
        if (!QuickGroups.canBundle(tags.size)) {
            // v1.4.2: 조용히 실패하지 않는다 — 왜 안 되는지 바로 알려 준다
            showToast(R.string.quick_need_two_items)
            return
        }
        val group = QuickGroups.planForTags(tags, tagGroups.toList(), UUID.randomUUID().toString())
        if (group == null) {
            showToast(R.string.quick_need_two_items)
            return
        }
        // v1.4.2: 새 그룹을 맨 앞에 두어 필터 바에서 새 📁 그룹 칩이 바로 보이게 한다
        val next = QuickGroups.prependGroup(tagGroups.toList(), group)
        hapticConfirm()
        clearSelectionState()
        refreshList()
        commitTagGroups(next) {
            if (!Session.unlocked) return@commitTagGroups
            activeGroupId = group.id
            activeTag = null
            refreshList()
            scrollFilterBarToNewGroup()
            // v1.4.1: 합쳐진 직후에만 그룹 제목을 묻는다 (확인·건너뛰기 모두 합친 그룹은 그대로 유지)
            showGroupRenameDialog(group) { showGroupCreatedSnackbar(group.id, null) }
        }
    }

    /** v1.4.2: 묶은 직후 필터 바를 맨 왼쪽으로 되돌려 새로 만든 📁 그룹 칩이 바로 보이게 한다 */
    private fun scrollFilterBarToNewGroup() {
        val sc = listTagScroll ?: return
        sc.post {
            try {
                sc.scrollTo(0, 0)
            } catch (_: Throwable) {
            }
        }
    }

    /** 메모 카드 2개 이상 선택 → 입력 없이 태그 또는 기본 태그(`묶음 N`)로 묶고 그룹 생성 + 바로 그룹 필터 적용 */
    private fun bundleSelectedMemos() {
        val all = memos.toList()
        val selected = all.filter { selectedMemoIds.contains(it.id) }
            .sortedWith(compareByDescending<MemoRecord> { it.pinned }.thenByDescending { it.updatedAt })
        if (selected.isEmpty()) {
            // v1.4.2: 조용히 돌아가지 않고 안내
            clearSelectionState()
            refreshList()
            showToast(R.string.quick_no_items)
            return
        }
        val plan = QuickGroups.planForMemos(
            selected = selected,
            allMemos = all,
            existingGroups = tagGroups.toList(),
            quickUnlocked = isQuickUnlocked(),
            defaultNameFormat = getString(R.string.quick_default_group_name_fmt),
            newId = UUID.randomUUID().toString()
        )
        if (plan == null) {
            showToast(R.string.quick_need_two_items)
            return
        }
        // v1.4.2: 새 그룹을 맨 앞에 두어 필터 바에서 새 📁 그룹 칩이 바로 보이게 한다
        val next = QuickGroups.prependGroup(tagGroups.toList(), plan.group)
        val toSave = if (plan.appliedTag != null) plan.updatedMemos else emptyList()
        val memoCount = selected.size
        // v1.4.2: 잠긴 메모만 묶으면 그룹 필터가 잠긴 메모를 숨겨 방금 묶은 메모가 사라져 보인다 →
        // 그럴 때는 그룹 필터를 켜지 않고 '전체' 목록에 그대로 둔다
        val activateFilter = QuickGroups.shouldActivateGroupFilter(selected, isQuickUnlocked())
        hapticConfirm()
        clearSelectionState()
        refreshList()
        worker.execute {
            try {
                for (m in toSave) vault.saveMemo(m)
                vault.saveTagGroups(next)
            } catch (e: Throwable) {
                main.post {
                    showAlertText(getString(R.string.editor_save_failed, e.message ?: e.javaClass.simpleName))
                }
                return@execute
            }
            main.post {
                if (!Session.unlocked) return@post
                for (u in toSave) {
                    val idx = memos.indexOfFirst { it.id == u.id }
                    if (idx >= 0) memos[idx] = u
                }
                tagGroups.clear()
                tagGroups.addAll(next)
                if (activateFilter) {
                    activeGroupId = plan.group.id
                    activeTag = null
                }
                refreshList()
                scrollFilterBarToNewGroup()
                // v1.4.1: 합쳐진 직후에만 그룹 제목을 묻는다
                showGroupRenameDialog(plan.group) { showGroupCreatedSnackbar(plan.group.id, memoCount) }
            }
        }
    }

    /** v1.4.1: 묶은 뒤 알림 막대 — 지금 이름으로 메시지를 만들고, '이름 바꾸기'로 제목 입력창을 다시 연다 */
    private fun showGroupCreatedSnackbar(groupId: String, memoCount: Int?) {
        val g = tagGroups.firstOrNull { it.id == groupId } ?: return
        val msg = if (memoCount == null) getString(R.string.quick_group_created, g.name)
        else getString(R.string.quick_memo_bundled, g.name, memoCount)
        showSnackbar(msg, getString(R.string.quick_rename_action)) {
            val current = tagGroups.firstOrNull { it.id == groupId } ?: return@showSnackbar
            showGroupRenameDialog(current, null)
        }
    }

    // ---------------------------------------------------------------- v1.4.4 기존 그룹에 메모·카테고리 추가

    /** v1.4.4: 그룹 폴더 '+ 추가' → 빠른 선택 시트 (기존 메모 넣기 / 이 그룹에 새 메모 작성) */
    private fun showGroupAddSheet(group: TagGroup) {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(6))
        }
        val existingBtn = btn(
            getString(R.string.group_add_existing_btn),
            rippleBg(rounded(pal.surface2, 14f, pal.accent, 1.5f), pal.ripple),
            pal.accent, 17f, 54
        ).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
        }
        val writeBtn = btn(
            getString(R.string.group_add_new_btn),
            rippleBg(rounded(pal.surface2, 14f, pal.border, 1f), pal.ripple),
            pal.text, 17f, 54
        ).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
        }
        col.addView(existingBtn, lpMatch())
        col.addView(writeBtn, lpMatch().also { it.topMargin = dp(8) })
        val dlg = AlertDialog.Builder(this)
            .setTitle(getString(R.string.group_add_sheet_title, group.name))
            .setView(col)
            .setNegativeButton(R.string.common_close, null)
            .create()
        existingBtn.setOnClickListener {
            try {
                dlg.dismiss()
            } catch (_: Throwable) {
            }
            showGroupAddCandidatesDialog(group)
        }
        writeBtn.setOnClickListener {
            try {
                dlg.dismiss()
            } catch (_: Throwable) {
            }
            openNewMemoInGroup(group)
        }
        dlg.setOnDismissListener { shownDialogs.remove(dlg) }
        dlg.show()
        shownDialogs.add(dlg)
    }

    /**
     * v1.4.4: 그룹에 아직 없는 메모를 골라 넣는 체크리스트 대화상자.
     * 그룹 없는 메모가 먼저, 다른 그룹에 든 메모가 뒤에 온다.
     * 개인정보 보호: 잠긴 메모(비밀 메모·개별 비밀번호)는 제목 + 🔒/🔑 + 저장 날짜만 보여 준다.
     */
    private fun showGroupAddCandidatesDialog(group: TagGroup) {
        val candidates = QuickGroups.candidatesForGroup(memos, group, tagGroups)
        if (candidates.isEmpty()) {
            showAlertText(getString(R.string.group_add_no_candidates))
            return
        }
        val picked = LinkedHashSet<String>()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(4))
        }
        val dlgRef = arrayOfNulls<AlertDialog>(1)
        val confirmRef = arrayOfNulls<TextView>(1)
        val refreshConfirm = Runnable {
            val b = confirmRef[0] ?: return@Runnable
            val n = picked.size
            val enabled = n > 0
            b.text = getString(R.string.group_add_confirm_btn, n)
            b.isEnabled = enabled
            b.isClickable = enabled
            b.alpha = if (enabled) 1f else 0.4f
            b.background = rippleBg(
                rounded(if (enabled) pal.accent else pal.chip, 14f, if (enabled) null else pal.border, 1f),
                if (enabled) rippleOnAccent() else pal.ripple
            )
            b.setTextColor(if (enabled) pal.onAccent else pal.textTertiary)
        }

        for (m in candidates) {
            val privacy = MemoCardPrivacy.visibilityFor(m)
            val locked = privacy.showLockIcon
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val badge = tv("", 15f, pal.accent, true, Gravity.CENTER)
            fun styleRow(pickedNow: Boolean) {
                row.background = rippleBg(
                    rounded(
                        if (pickedNow) pal.chip else pal.surface,
                        14f,
                        if (pickedNow) pal.accent else pal.border,
                        if (pickedNow) 2f else 1f
                    ),
                    pal.ripple
                )
                badge.text = if (pickedNow) "✓" else ""
                badge.setTextColor(if (pickedNow) pal.onAccent else pal.accent)
                badge.background = rounded(
                    if (pickedNow) pal.accent else Color.TRANSPARENT,
                    13f,
                    if (pickedNow) null else pal.accent,
                    1.5f
                )
            }
            styleRow(false)
            row.addView(badge, LinearLayout.LayoutParams(dp(26), dp(26)).also { it.marginEnd = dp(10) })
            val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleText = if (m.title.isBlank()) getString(R.string.list_no_title) else m.title
            // v1.4.7: 제목 옆 아이콘 (잠긴 메모도 아이콘만은 제목과 함께 보이고 내용은 계속 숨김)
            val itemIcon = MemoIcons.display(m.icon)
            if (itemIcon.isNotEmpty()) {
                titleRow.addView(
                    tv(itemIcon, 17f, pal.text, false, Gravity.CENTER).apply {
                        maxLines = 1
                        setPadding(0, 0, dp(5), 0)
                    }
                )
            }
            titleRow.addView(
                tv(titleText, 17f, pal.text, true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, WRAP, 1f)
            )
            if (locked) {
                // 잠긴 메모는 제목 옆에 🔒/🔑 만 (본문·사진·태그는 절대 표시하지 않음)
                titleRow.addView(
                    tv(privacy.lockIcon ?: MemoCardPrivacy.ICON_SECRET, 15f, pal.accent).apply {
                        setPadding(dp(6), 0, dp(2), 0)
                    }
                )
            }
            textCol.addView(titleRow, lpMatch())
            if (privacy.showBody) {
                val previewText = if (m.body.isBlank()) getString(R.string.list_no_body) else m.body.replace('\n', ' ')
                textCol.addView(
                    tv(previewText, 14f, pal.textSecondary).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    lpMatch().also { it.topMargin = dp(2) }
                )
            }
            textCol.addView(
                tv(getString(R.string.list_saved_at, formatDate(m.updatedAt)), 13f, pal.textSecondary).apply { maxLines = 1 },
                lpMatch().also { it.topMargin = dp(3) }
            )
            row.addView(textCol, LinearLayout.LayoutParams(0, WRAP, 1f))
            row.setOnClickListener {
                val nowPicked = if (picked.contains(m.id)) {
                    picked.remove(m.id)
                    false
                } else {
                    picked.add(m.id)
                    true
                }
                styleRow(nowPicked)
                refreshConfirm.run()
            }
            col.addView(row, lpMatch().also { it.bottomMargin = dp(8) })
        }

        val listScroll = MaxHeightScrollView(this).apply {
            maxHeight = dp(340)
            addView(col, ViewGroup.LayoutParams(MATCH, WRAP))
        }
        // 왼손잡이 배려: 확인 '추가 (N)' 버튼은 왼쪽 아래
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }
        val confirmBtn = btn(
            getString(R.string.group_add_confirm_btn, 0),
            rippleBg(rounded(pal.chip, 14f, pal.border, 1f), pal.ripple),
            pal.textTertiary, 16f, 48
        ).apply {
            setPadding(dp(20), 0, dp(20), 0)
            isEnabled = false
            isClickable = false
            alpha = 0.4f
            setOnClickListener {
                if (picked.isEmpty()) return@setOnClickListener
                val ids = picked.toList()
                try {
                    dlgRef[0]?.dismiss()
                } catch (_: Throwable) {
                }
                commitMemosIntoGroup(ids, group.id) { added, g ->
                    showSnackbar(getString(R.string.group_memos_added_msg, g.name, added), null, null)
                }
            }
        }
        confirmRef[0] = confirmBtn
        bottom.addView(confirmBtn, lpWrap())
        val cancelBtn = tv(getString(R.string.common_cancel), 14f, pal.textSecondary, true, Gravity.CENTER).apply {
            background = rippleBg(rounded(pal.surface, 12f, pal.border, 1f), pal.ripple)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            minHeight = dp(44)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener {
                try {
                    dlgRef[0]?.dismiss()
                } catch (_: Throwable) {
                }
            }
        }
        bottom.addView(cancelBtn, lpWrap().also { it.marginStart = dp(8) })

        val rootCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rootCol.addView(listScroll, lpMatch())
        rootCol.addView(bottom, lpMatch())

        val dlg = AlertDialog.Builder(this)
            .setTitle(getString(R.string.group_add_pick_title, group.name))
            .setView(rootCol)
            .create()
        dlgRef[0] = dlg
        dlg.setOnDismissListener { shownDialogs.remove(dlg) }
        dlg.show()
        shownDialogs.add(dlg)
    }

    /**
     * v1.5.6: 고른 메모들을 기존 그룹 폴더에 넣는다 — 메모의 태그는 바꾸지 않고 그 그룹의 memoIds 에 ID 를 더한다.
     * 옛 태그 기반 그룹이면 먼저 지금 맞는 메모를 memoIds 로 고정하므로 넣기 전에 보이던 메모가 사라지지 않고,
     * 태그가 겹치는 무관한 메모가 끌려오지도 않는다. 저장한 뒤 그 그룹 폴더로 전환해 바로 다시 그린다.
     */
    private fun commitMemosIntoGroup(
        memoIds: Collection<String>,
        groupId: String,
        onDone: ((addedCount: Int, group: TagGroup) -> Unit)? = null
    ) {
        val g = tagGroups.firstOrNull { it.id == groupId } ?: return
        val selected = memos.filter { memoIds.contains(it.id) }
        if (selected.isEmpty()) {
            showToast(R.string.quick_no_items)
            return
        }
        val plan = QuickGroups.addMemosToGroup(selected, g, memos.toList())
        val next = tagGroups.map { if (it.id == g.id) plan.group else it }
        val addedCount = plan.addedCount
        hapticConfirm()
        clearSelectionState()
        if (currentScreen == SCREEN_LIST) refreshList()
        commitTagGroups(next) {
            if (!Session.unlocked) return@commitTagGroups
            activeGroupId = plan.group.id
            activeTag = null
            if (currentScreen == SCREEN_LIST) refreshList()
            onDone?.invoke(addedCount, plan.group)
        }
    }

    /**
     * v1.5.6: 그룹 폴더의 '+ 추가' → '이 그룹에 새 메모 작성': 태그를 붙이지 않고 빈 새 메모를 연다.
     * 저장하면 [saveEditor] 가 그 새 메모의 ID 를 이 그룹의 memoIds 에 넣는다 (옛 태그 기반 그룹이면 먼저 고정).
     */
    private fun openNewMemoInGroup(group: TagGroup) {
        openNewMemo()
        pendingNewMemoGroupId = group.id
    }

    /** v1.4.4: 목록의 '+ 새 메모' — 그룹 폴더 안이면 저장 시 그 그룹의 memoIds 에 들어가게 한다 */
    private fun openNewMemoForCurrentView() {
        val g = activeGroupId?.let { id -> tagGroups.firstOrNull { it.id == id } }
        if (g != null) openNewMemoInGroup(g) else openNewMemo()
    }

    /** v1.4.4: 선택 막대 '➕ 그룹에 추가' — 1개 이상 선택 + 기존 그룹 1개 이상일 때 */
    private fun onAddToGroupClick() {
        val count = if (selectionMode == SELECT_TAGS) selectedTagMap.size else selectedMemoIds.size
        if (!QuickGroups.canAddToExistingGroup(count, tagGroups.size)) return
        showExistingGroupPicker()
    }

    /** v1.4.4: 기존 그룹 폴더를 한 번에 고르는 목록 (`📁 이름 (N)`) — 누르면 바로 넣는다 */
    private fun showExistingGroupPicker() {
        if (tagGroups.isEmpty()) return
        val groups = tagGroups.toList()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(4))
        }
        val scroll = MaxHeightScrollView(this).apply {
            maxHeight = dp(360)
            addView(col, ViewGroup.LayoutParams(MATCH, WRAP))
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.group_add_pick_folder_title)
            .setView(scroll)
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        for (g in groups) {
            val count = QuickGroups.countMemosInGroup(memos, g)
            val row = btn(
                getString(R.string.group_add_folder_row, g.name, count),
                rippleBg(rounded(pal.surface2, 14f, pal.border, 1f), pal.ripple),
                pal.text, 17f, 52
            ).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(dp(16), 0, dp(16), 0)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setOnClickListener {
                    try {
                        dlg.dismiss()
                    } catch (_: Throwable) {
                    }
                    addSelectionToExistingGroup(g)
                }
            }
            col.addView(row, lpMatch().also { it.bottomMargin = dp(8) })
        }
        dlg.setOnDismissListener { shownDialogs.remove(dlg) }
        dlg.show()
        shownDialogs.add(dlg)
    }

    /** v1.4.4: 선택 막대에서 고른 항목을 고른 기존 그룹에 넣는다 */
    private fun addSelectionToExistingGroup(group: TagGroup) {
        when (selectionMode) {
            SELECT_TAGS -> addSelectedTagsToExistingGroup(group)
            SELECT_MEMOS -> {
                val ids = selectedMemoIds.toList()
                if (ids.isEmpty()) return
                commitMemosIntoGroup(ids, group.id) { added, g ->
                    showSnackbar(getString(R.string.group_memos_added_msg, g.name, added), null, null)
                }
            }
        }
    }

    /** v1.4.4: 고른 카테고리(태그)들을 기존 그룹에 합치고 tag_groups.enc 로 저장 */
    private fun addSelectedTagsToExistingGroup(group: TagGroup) {
        val tags = selectedTagMap.values.toList()
        if (tags.isEmpty()) return
        val updated = TagGroups.withAddedTags(group, tags)
        val addedCount = updated.tags.count { t -> !TagGroups.containsTag(group, t) }
        val next = QuickGroups.addTagsToGroup(tagGroups.toList(), group.id, tags)
        hapticConfirm()
        clearSelectionState()
        refreshList()
        commitTagGroups(next) {
            if (!Session.unlocked) return@commitTagGroups
            activeGroupId = updated.id
            activeTag = null
            refreshList()
            val msg = if (addedCount > 0) getString(R.string.group_tags_added_msg, updated.name, addedCount)
            else getString(R.string.group_tags_already_in)
            showSnackbar(msg, null, null)
        }
    }

    /**
     * v1.4.1: 합쳐진 그룹의 제목을 바로 묻는 가벼운 한 칸 대화상자.
     * 스마트 이름이 미리 채워지고 전체 선택되어 있어 그대로 [확인]을 누르면 이름을 유지하고,
     * 바로 입력하고 [확인]을 누르면 새 제목으로 바꾼다.
     * [건너뛰기] · 바깥 누르기 · 뒤로 가기는 합친 그룹을 그대로 둔다 (묶음을 되돌리지 않는다).
     */
    private fun showGroupRenameDialog(group: TagGroup, onDone: ((TagGroup) -> Unit)?) {
        var handledByConfirm = false
        val nameEt = EditText(this).apply {
            hint = getString(R.string.tag_group_name_hint)
            setHintTextColor(pal.textTertiary)
            setTextColor(pal.text)
            textSize = 18f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            background = rounded(pal.surface2, 12f, pal.border, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setText(group.name)
            setSelection(0, group.name.length)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(10), dp(22), dp(8))
        }
        col.addView(nameEt, lpMatch())

        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.quick_post_group_title)
            .setView(col)
            .setPositiveButton(R.string.common_ok, null)
            .setNegativeButton(R.string.quick_skip_btn, null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = TagGroups.normalizeName(nameEt.text.toString())
                if (name.isEmpty()) {
                    nameEt.error = getString(R.string.tag_group_name_required)
                    nameEt.requestFocus()
                    return@setOnClickListener
                }
                handledByConfirm = true
                try {
                    dlg.dismiss()
                } catch (_: Throwable) {
                }
                if (name == group.name) {
                    onDone?.invoke(group)
                    return@setOnClickListener
                }
                val updated = TagGroups.withChanges(group, name, group.tags)
                val next = tagGroups.toMutableList()
                val idx = next.indexOfFirst { it.id == updated.id }
                if (idx >= 0) next[idx] = updated else next.add(updated)
                commitTagGroups(next) {
                    showToast(R.string.tag_group_saved)
                    when (currentScreen) {
                        SCREEN_LIST -> refreshList()
                        SCREEN_TAG_GROUPS -> showTagGroups()
                    }
                    onDone?.invoke(updated)
                }
            }
            nameEt.requestFocus()
            nameEt.setSelection(0, nameEt.text.length)
            try {
                dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
                val imm = getSystemService(InputMethodManager::class.java)
                imm?.showSoftInput(nameEt, InputMethodManager.SHOW_IMPLICIT)
            } catch (_: Throwable) {
            }
        }
        dlg.setOnDismissListener {
            shownDialogs.remove(dlg)
            if (!handledByConfirm) onDone?.invoke(group)
        }
        dlg.show()
        shownDialogs.add(dlg)
    }

    /** v1.4.0: 화면 아래에 잠깐 떠는 알림 막대 — 메시지 + 선택적 동작 버튼(예: 이름 바꾸기) */
    private fun showSnackbar(message: String, actionLabel: String?, onAction: (() -> Unit)? = null) {
        dismissSnackbar()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(pal.surface2, 16f, pal.accent, 1.5f)
            setPadding(dp(16), dp(10), dp(10), dp(10))
            elevation = dp(10).toFloat()
            alpha = 0f
            translationY = dp(12).toFloat()
        }
        bar.addView(tv(message, 14.5f, pal.text, true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (actionLabel != null && onAction != null) {
            val act = tv(actionLabel, 14f, pal.accent, true, Gravity.CENTER).apply {
                background = rippleBg(rounded(pal.chip, 12f), pal.ripple)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dismissSnackbar()
                    onAction()
                }
            }
            bar.addView(act, lpWrap().also { it.marginStart = dp(8) })
        }
        rootFrame.addView(bar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).also {
            it.setMargins(dp(16), 0, dp(16), dp(14))
        })
        bar.animate().alpha(1f).translationY(0f).setDuration(170).start()
        snackbarView = bar
        val r = Runnable {
            if (snackbarView === bar) {
                bar.animate().alpha(0f).translationY(dp(10).toFloat()).setDuration(150).withEndAction {
                    if (snackbarView === bar) {
                        snackbarView = null
                        try {
                            rootFrame.removeView(bar)
                        } catch (_: Throwable) {
                        }
                    }
                }.start()
            }
        }
        snackbarRunnable = r
        main.postDelayed(r, 5000L)
    }

    private fun dismissSnackbar() {
        snackbarRunnable?.let { main.removeCallbacks(it) }
        snackbarRunnable = null
        val v = snackbarView ?: return
        snackbarView = null
        try {
            rootFrame.removeView(v)
        } catch (_: Throwable) {
        }
    }

    private fun updateQuickPill() {
        val pill = listQuickPill ?: return
        if (isQuickUnlocked()) {
            pill.text = getString(R.string.quick_lock_btn)
            pill.setTextColor(pal.onAccent)
            pill.background = rippleBg(rounded(pal.accent, 16f), rippleOnAccent())
        } else {
            pill.text = getString(R.string.quick_verify_btn)
            pill.setTextColor(pal.accent)
            pill.background = rippleBg(rounded(pal.surface2, 16f, pal.accent, 1.5f), pal.ripple)
        }
    }

    /**
     * v1.5.6: 순서 잠금 알약 표시 — 잠금 중이면 중립 테두리 '🔒 순서 잠금', 풀려 있으면 파란 '↕ 순서 이동'.
     */
    private fun updateDragLockPill() {
        val pill = listDragLockPill ?: return
        val locked = prefs.dragReorderLocked
        if (locked) {
            pill.text = getString(R.string.list_drag_lock_locked)
            pill.setTextColor(pal.text)
            pill.background = rippleBg(rounded(pal.surface2, 16f, pal.border, 1.5f), pal.ripple)
        } else {
            pill.text = getString(R.string.list_drag_lock_unlocked)
            pill.setTextColor(pal.onAccent)
            pill.background = rippleBg(rounded(pal.accent, 16f), rippleOnAccent())
        }
        pill.contentDescription = getString(R.string.list_drag_lock_toggle_desc)
    }

    /** v1.5.6: 알약을 누를 때마다 순서 잠금 ↔ 순서 이동을 바꾼다 (저장된 메모 순서는 건드리지 않는다) */
    private fun onDragLockPillClick() {
        prefs.dragReorderLocked = !prefs.dragReorderLocked
        val locked = prefs.dragReorderLocked
        hapticConfirm()
        showToast(if (locked) R.string.settings_drag_lock_on_toast else R.string.settings_drag_lock_off_toast)
        if (currentScreen == SCREEN_LIST) refreshList()
    }

    /** 빠른 확인 남은 분 표시/만료를 갱신하도록 예약 */
    private fun scheduleQuickTick(quickActive: Boolean, now: Long) {
        quickTickRunnable?.let { main.removeCallbacks(it) }
        quickTickRunnable = null
        if (!quickActive) return
        val delay = minOf(Session.quickUnlockedUntilMs - now + 150L, 30_000L).coerceAtLeast(150L)
        val r = Runnable {
            if (currentScreen == SCREEN_LIST && Session.unlocked) refreshList()
        }
        quickTickRunnable = r
        main.postDelayed(r, delay)
    }

    private fun onQuickPillClick() {
        if (isQuickUnlocked()) {
            clearQuickUnlock()
            if (prefs.appLockEnabled) {
                lockNow()
            } else {
                showToast(R.string.quick_verify_locked_toast)
                refreshList()
            }
            return
        }
        // 한 번 누르면: 지문/얼굴(켜져 있으면) → 없으면 앱 기본 PIN
        if (prefs.biometricEnabled && BiometricHelper.canAuthenticate(this)) {
            launchBiometric(
                title = getString(R.string.biometric_unlock_title),
                subtitle = getString(R.string.biometric_unlock_subtitle),
                onSuccess = { quickUnlockGranted() },
                onFailure = { showToast(R.string.biometric_failed) }
            )
            return
        }
        val stored = PinHasher.decode(prefs.pinHash)
        if (stored != null) {
            showMasterPinQuickScreen(stored)
        } else {
            val dlg = AlertDialog.Builder(this)
                .setTitle(R.string.quick_verify_no_method_title)
                .setMessage(R.string.quick_verify_no_method_msg)
                .setPositiveButton(R.string.quick_verify_go_settings) { _, _ -> showSettings() }
                .setNegativeButton(R.string.common_cancel, null)
                .create()
            dlg.show()
            track(dlg)
        }
    }

    private fun quickUnlockGranted() {
        activateQuickUnlock()
        showToast(R.string.quick_verify_unlocked_toast)
        if (currentScreen == SCREEN_LIST) refreshList()
    }

    private fun showMasterPinQuickScreen(stored: PinHasher.StoredPin) {
        val fmt = prefs.pinFormat
        lateinit var controller: PinKeypadController

        val cancelAction: () -> Unit = {
            activeLongDialog?.dismissSilently()
            activeLongDialog = null
            clearModalPinState()
            showList()
        }

        fun openLong() {
            if (activePinController !== controller) return
            showLongPinDialog(
                title = getString(R.string.app_name),
                desc = getString(R.string.memo_unlock_desc_master),
                hint = getString(R.string.memo_unlock_master_hint),
                numeric = true,
                onSubmit = { input, dlg ->
                    if (!PinHasher.isValidPin(input)) {
                        dlg.showError(getString(R.string.pin_create_invalid))
                    } else {
                        dlg.clearError()
                        dlg.setBusy(true)
                        worker.execute {
                            val ok = PinHasher.verify(input, stored)
                            main.post {
                                if (activePinController !== controller) {
                                    dlg.dismissSilently()
                                    return@post
                                }
                                if (ok) {
                                    dlg.dismiss()
                                    prefs.pinFormat = PinKeypad.formatOf(input)
                                    clearModalPinState()
                                    showList()
                                    quickUnlockGranted()
                                } else {
                                    dlg.showError(getString(R.string.lock_wrong_pin))
                                }
                            }
                        }
                    }
                }
            )
        }

        fun verifyNumeric(pin: String) {
            controller.setErrorText(null)
            controller.setBusy(true)
            worker.execute {
                val ok = PinHasher.verify(pin, stored)
                main.post {
                    if (activePinController !== controller) return@post
                    if (ok) {
                        prefs.pinFormat = PinKeypad.FORMAT_FOUR_DIGITS
                        clearModalPinState()
                        showList()
                        quickUnlockGranted()
                    } else {
                        controller.showError(getString(R.string.lock_wrong_pin))
                    }
                }
            }
        }

        val c = keypad(
            PinKeypadOptions(
                title = getString(R.string.app_name),
                prompt = getString(R.string.pin_prompt),
                onCancel = cancelAction,
                showLongFallback = PinKeypad.showsLongFallback(fmt),
                longFallbackLabel = getString(R.string.pin_long_fallback),
                onLongFallback = { openLong() },
                onSubmit = { pin -> verifyNumeric(pin) }
            )
        )
        controller = c
        presentPinScreen(c, modalCancel = cancelAction)
        if (fmt == PinKeypad.FORMAT_LONG) main.post { if (activePinController === c) openLong() }
    }

    // ---------------------------------------------------------------- unlock helpers (v1.1.0)

    /** 비밀번호 입력란 + 👁 보기/숨기기 버튼 한 줄 */
    private fun buildPasswordRow(hintText: String, numeric: Boolean = false): Pair<LinearLayout, EditText> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val et = EditText(this).apply {
            hint = hintText
            setHintTextColor(pal.textTertiary)
            setTextColor(pal.text)
            textSize = 17f
            isSingleLine = true
            background = rounded(pal.surface2, 12f, pal.border, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        var hidden = true
        lateinit var eye: TextView
        fun applyType() {
            val base = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
            val variation = if (hidden) {
                if (numeric) InputType.TYPE_NUMBER_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                if (numeric) 0 else InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            }
            val start = et.selectionStart
            et.inputType = base or variation
            try {
                if (start >= 0) et.setSelection(start.coerceAtMost(et.text.length))
            } catch (_: Throwable) {
            }
            eye.text = if (hidden) "👁" else "🙈"
            eye.contentDescription = getString(if (hidden) R.string.memo_unlock_show_pw else R.string.memo_unlock_hide_pw)
        }
        eye = tv("👁", 17f, pal.textSecondary, false, Gravity.CENTER).apply {
            background = rippleBg(rounded(pal.surface2, 12f, pal.border, 1f), pal.ripple)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                hidden = !hidden
                applyType()
            }
        }
        row.addView(et, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(eye, LinearLayout.LayoutParams(dp(46), dp(46)).also { it.marginStart = dp(8) })
        applyType()
        return row to et
    }

    /**
     * 잠긴 메모를 열기 전 전체 화면 PIN 키패드 (또는 개별 비밀번호 변경/해제 전 본인 확인).
     * - 개별 비밀번호가 있으면 그 비밀번호 · 👆 지문 · 앱 기본 PIN으로 열기 중 선택
     * - 비밀 메모만 있으면 앱 기본 PIN 또는 👆 지문
     * - ⏱ 10분간 해제 유지(기본 켜짐)를 켜 두면 성공 후 10분 빠른 확인 세션을 켠다
     * - 4번째 숫자를 누르면 확인 버튼 없이 바로 검증하고, 틀리면 점이 흔들리며 지워진다
     */
    private fun showMemoUnlockDialog(
        m: MemoRecord,
        allowMasterSwitch: Boolean,
        titleRes: Int = if (m.hasIndividualLock) R.string.memo_unlock_title else R.string.memo_unlock_title_secret,
        descOverrideRes: Int? = null,
        onFormatLearned: ((Int) -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        onUnlocked: () -> Unit
    ) {
        val hasMemoPw = m.hasIndividualLock
        val masterStored = PinHasher.decode(prefs.pinHash)
        val canBio = prefs.biometricEnabled && BiometricHelper.canAuthenticate(this)
        val inputPossible = hasMemoPw || masterStored != null

        if (!inputPossible && !canBio) {
            showAlertText(
                getString(R.string.memo_unlock_title_secret),
                getString(R.string.memo_unlock_secret_no_pin),
                positiveRes = R.string.quick_verify_go_settings,
                onPositive = { showSettings() }
            )
            return
        }

        var useMaster = !hasMemoPw
        var keep10 = true
        var bioTried = false
        val canSwitch = hasMemoPw && masterStored != null && allowMasterSwitch
        lateinit var controller: PinKeypadController

        fun titleText(): String = when {
            descOverrideRes != null -> getString(titleRes)
            hasMemoPw -> m.title.ifBlank { getString(R.string.list_no_title) }
            else -> getString(R.string.app_name)
        }

        fun promptFor(): String = when {
            !inputPossible -> getString(R.string.memo_unlock_no_master_hint)
            descOverrideRes != null -> getString(descOverrideRes)
            useMaster -> getString(R.string.pin_prompt)
            else -> getString(R.string.memo_unlock_desc_memo)
        }

        fun hintFor(): String? =
            if (!useMaster && !m.lockHint.isNullOrBlank()) getString(R.string.memo_unlock_hint_label, m.lockHint) else null

        fun formatForMode(): Int = if (useMaster) prefs.pinFormat else m.lockDigits

        val cancelAction: () -> Unit = {
            activeLongDialog?.dismissSilently()
            activeLongDialog = null
            clearModalPinState()
            (onCancel ?: { showList() }).invoke()
        }

        fun unlockSuccess() {
            activeLongDialog?.dismissSilently()
            activeLongDialog = null
            clearModalPinState()
            if (keep10) activateQuickUnlock()
            onUnlocked()
        }

        fun launchBio() {
            if (!canBio) return
            launchBiometric(
                title = getString(R.string.memo_unlock_biometric_title),
                subtitle = getString(R.string.memo_unlock_biometric_subtitle),
                onSuccess = { if (activePinController === controller) unlockSuccess() },
                onFailure = { showToast(R.string.biometric_failed) }
            )
        }

        fun openLong() {
            if (activePinController !== controller || !inputPossible) return
            val modeMaster = useMaster
            showLongPinDialog(
                title = titleText(),
                desc = getString(if (modeMaster) R.string.memo_unlock_desc_master else R.string.memo_unlock_desc_memo),
                hint = getString(if (modeMaster) R.string.memo_unlock_master_hint else R.string.memo_unlock_password_hint),
                numeric = modeMaster,
                onSubmit = { input, dlg ->
                    if (modeMaster && !PinHasher.isValidPin(input)) {
                        dlg.showError(getString(R.string.pin_create_invalid))
                    } else {
                        dlg.clearError()
                        dlg.setBusy(true)
                        worker.execute {
                            val ok = if (modeMaster) {
                                masterStored != null && PinHasher.verify(input, masterStored)
                            } else {
                                MemoLock.verify(input, m.lockSalt, m.lockHash, m.lockIterations)
                            }
                            main.post {
                                if (activePinController !== controller) {
                                    dlg.dismissSilently()
                                    return@post
                                }
                                if (ok) {
                                    dlg.dismiss()
                                    val fmt = PinKeypad.formatOf(input)
                                    if (modeMaster) {
                                        if (prefs.pinFormat != fmt) prefs.pinFormat = fmt
                                    } else if (m.lockDigits != fmt) {
                                        onFormatLearned?.invoke(fmt)
                                    }
                                    unlockSuccess()
                                } else {
                                    dlg.showError(getString(if (modeMaster) R.string.lock_wrong_pin else R.string.memo_unlock_wrong))
                                }
                            }
                        }
                    }
                }
            )
        }

        fun verifyNumericCode(pin: String) {
            controller.setErrorText(null)
            controller.setBusy(true)
            val modeMaster = useMaster
            worker.execute {
                val ok = if (modeMaster) {
                    masterStored != null && PinHasher.verify(pin, masterStored)
                } else {
                    MemoLock.verify(pin, m.lockSalt, m.lockHash, m.lockIterations)
                }
                main.post {
                    if (activePinController !== controller) return@post
                    if (ok) {
                        if (modeMaster) {
                            if (prefs.pinFormat != PinKeypad.FORMAT_FOUR_DIGITS) prefs.pinFormat = PinKeypad.FORMAT_FOUR_DIGITS
                        } else if (m.lockDigits != PinKeypad.FORMAT_FOUR_DIGITS) {
                            onFormatLearned?.invoke(PinKeypad.FORMAT_FOUR_DIGITS)
                        }
                        unlockSuccess()
                    } else {
                        controller.showError(getString(if (modeMaster) R.string.lock_wrong_pin else R.string.memo_unlock_wrong))
                    }
                }
            }
        }

        fun applyMode() {
            controller.resetInput()
            controller.setErrorText(null)
            controller.setPrompt(promptFor())
            controller.setHint(hintFor())
            controller.setSwitch(canSwitch, getString(if (useMaster) R.string.memo_unlock_memo_pw_btn else R.string.memo_unlock_master_btn))
            val fmt = formatForMode()
            controller.setLongFallbackVisible(PinKeypad.showsLongFallback(fmt))
            if (fmt == PinKeypad.FORMAT_LONG) main.post { if (activePinController === controller) openLong() }
        }

        val initialFmt = formatForMode()
        val c = keypad(
            PinKeypadOptions(
                title = titleText(),
                prompt = promptFor(),
                onCancel = cancelAction,
                showBiometric = canBio,
                onBiometric = { launchBio() },
                hintText = hintFor(),
                showKeep10 = true,
                keep10Default = true,
                onKeep10Changed = { keep10 = it },
                switchLabel = if (canSwitch) getString(if (useMaster) R.string.memo_unlock_memo_pw_btn else R.string.memo_unlock_master_btn) else null,
                onSwitch = {
                    if (canSwitch) {
                        useMaster = !useMaster
                        applyMode()
                    }
                },
                showLongFallback = inputPossible && PinKeypad.showsLongFallback(initialFmt),
                longFallbackLabel = getString(R.string.pin_long_fallback),
                onLongFallback = { openLong() },
                onSubmit = { pin -> if (inputPossible) verifyNumericCode(pin) }
            )
        )
        controller = c
        presentPinScreen(c, modalCancel = cancelAction)
        if (!inputPossible) {
            c.setBusy(true)
            c.setSwitch(false, null)
            c.setLongFallbackVisible(false)
        }
        if (canBio && prefs.autoBiometricLockedMemo && !bioTried) {
            bioTried = true
            main.postDelayed({ if (activePinController === controller && !isFinishing) launchBio() }, 350)
        }
        if (inputPossible && initialFmt == PinKeypad.FORMAT_LONG) main.post { if (activePinController === c) openLong() }
    }

    /** 앱 기본 PIN(4자리) 만들기 — 전체 화면 키패드로 입력 → 한 번 더 확인 → 자동 저장 */
    private fun showCreateMasterPinFlow(restore: () -> Unit, onFinished: (Boolean) -> Unit = {}) {
        var step = 1
        val flow = PinKeypad.SetupFlow()
        lateinit var controller: PinKeypadController

        fun finish(ok: Boolean) {
            activeLongDialog?.dismissSilently()
            activeLongDialog = null
            clearModalPinState()
            restore()
            onFinished(ok)
        }

        fun showStep(s: Int, errorMessage: String?) {
            step = s
            if (s == 1) flow.reset()
            val c = keypad(
                PinKeypadOptions(
                    title = getString(R.string.pin_create_title),
                    prompt = getString(if (s == 1) R.string.pin_prompt_new else R.string.pin_prompt_confirm),
                    onCancel = { finish(false) },
                    initialError = errorMessage,
                    footerNote = if (s == 1) getString(R.string.pin_create_desc) else null,
                    onSubmit = { pin ->
                        if (step == 1) {
                            if (flow.submitFirst(pin)) showStep(2, null)
                        } else if (!flow.submitConfirm(pin)) {
                            showStep(1, getString(R.string.pin_create_mismatch))
                        } else {
                            controller.setBusy(true)
                            worker.execute {
                                val stored = PinHasher.create(pin, PinHasher.DEFAULT_ITERATIONS)
                                val encoded = PinHasher.encode(stored)
                                main.post {
                                    prefs.pinHash = encoded
                                    prefs.pinFormat = PinKeypad.FORMAT_FOUR_DIGITS
                                    showToast(R.string.pin_create_saved)
                                    finish(true)
                                }
                            }
                        }
                    }
                )
            )
            controller = c
            presentPinScreen(c, modalCancel = { finish(false) })
        }
        showStep(1, null)
    }

    // ---------------------------------------------------------------- editor per-memo lock

    private fun draftLockMemo(d: Draft): MemoRecord = MemoRecord(
        id = d.id, title = "", body = "", tags = emptyList(), pinned = false, isSecret = false,
        createdAt = 0, updatedAt = 0, photos = emptyList(),
        lockSalt = d.lockSalt, lockHash = d.lockHash, lockIterations = d.lockIterations, lockHint = d.lockHint,
        lockDigits = d.lockDigits, icon = d.icon
    )

    private fun onEditorLockRowClick() {
        val d = draft ?: return
        collectEditorIntoDraft()
        if (d.lockHash.isNullOrBlank()) {
            showSetMemoPasswordFlow(d)
        } else {
            // 변경·해제 전에 현재 비밀번호 · 앱 기본 PIN · 지문 중 하나로 본인 확인
            showMemoUnlockDialog(
                draftLockMemo(d),
                allowMasterSwitch = PinHasher.decode(prefs.pinHash) != null,
                titleRes = R.string.editor_memo_lock_manage_title,
                descOverrideRes = R.string.editor_memo_lock_verify_first,
                onFormatLearned = { fmt -> d.lockDigits = fmt },
                onCancel = { showEditor() }
            ) {
                showEditor()
                showMemoLockOptionsDialog(d)
            }
        }
    }

    private fun showMemoLockOptionsDialog(d: Draft) {
        val items = arrayOf(
            getString(R.string.editor_memo_lock_change),
            getString(R.string.editor_memo_lock_remove)
        )
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.editor_memo_lock_manage_title)
            .setItems(items) { _, which ->
                if (which == 0) {
                    showSetMemoPasswordFlow(d)
                } else {
                    d.lockSalt = null
                    d.lockHash = null
                    d.lockIterations = 0
                    d.lockHint = null
                    d.lockDigits = PinKeypad.FORMAT_UNKNOWN
                    renderEditorLockRow()
                    showToast(R.string.editor_memo_lock_removed)
                }
            }
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.show()
        track(dlg)
    }

    /** v1.2.0: 이 메모 개별 비밀번호(4자리 숫자 키패드) 정하기 — 입력 → 한 번 더 → 선택 힌트 → 적용 */
    private fun showSetMemoPasswordFlow(d: Draft) {
        var step = 1
        val flow = PinKeypad.SetupFlow()
        lateinit var controller: PinKeypadController

        val cancelAction: () -> Unit = {
            activeLongDialog?.dismissSilently()
            activeLongDialog = null
            clearModalPinState()
            showEditor()
        }

        fun finishWithHint(pin: String) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), dp(8), dp(22), dp(4))
            }
            col.addView(tv(getString(R.string.editor_memo_lock_hint_hint), 13f, pal.textTertiary), lpMatch())
            val hintEt = EditText(this).apply {
                hint = getString(R.string.editor_memo_lock_hint_hint)
                setHintTextColor(pal.textTertiary)
                setTextColor(pal.text)
                textSize = 16f
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT
                background = rounded(pal.surface2, 12f, pal.border, 1f)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                setText(d.lockHint ?: "")
            }
            col.addView(hintEt, lpMatch().also { it.topMargin = dp(8) })
            var applied = false
            fun apply(hint: String) {
                if (applied) return
                applied = true
                worker.execute {
                    val fields = MemoLock.create(pin, hint, MemoLock.DEFAULT_ITERATIONS)
                    main.post {
                        d.lockSalt = fields.salt
                        d.lockHash = fields.hash
                        d.lockIterations = fields.iterations
                        d.lockHint = fields.hint
                        d.lockDigits = PinKeypad.FORMAT_FOUR_DIGITS
                        if (currentScreen == SCREEN_EDITOR && draft === d) {
                            showEditor()
                            showToast(R.string.editor_memo_lock_set_done)
                        }
                    }
                }
            }
            val dlg = AlertDialog.Builder(this)
                .setTitle(R.string.pin_hint_dialog_title)
                .setView(col)
                .setPositiveButton(R.string.action_save, null)
                .setNegativeButton(R.string.pin_hint_skip) { _, _ -> apply("") }
                .create()
            dlg.setCancelable(false)
            dlg.setCanceledOnTouchOutside(false)
            dlg.setOnShowListener {
                dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    try {
                        dlg.dismiss()
                    } catch (_: Throwable) {
                    }
                    apply(hintEt.text.toString())
                }
            }
            dlg.show()
            track(dlg)
        }

        fun showStep(s: Int, errorMessage: String?) {
            step = s
            if (s == 1) flow.reset()
            val c = keypad(
                PinKeypadOptions(
                    title = getString(R.string.editor_memo_lock_set_title),
                    prompt = getString(if (s == 1) R.string.pin_prompt_new else R.string.pin_prompt_confirm),
                    onCancel = cancelAction,
                    initialError = errorMessage,
                    showLongFallback = true,
                    longFallbackLabel = getString(R.string.pin_long_fallback),
                    onLongFallback = {
                        activeLongDialog?.dismissSilently()
                        activeLongDialog = null
                        clearModalPinState()
                        showSetMemoPasswordDialog(d) { showEditor() }
                    },
                    onSubmit = { pin ->
                        if (step == 1) {
                            if (flow.submitFirst(pin)) showStep(2, null)
                        } else if (!flow.submitConfirm(pin)) {
                            showStep(1, getString(R.string.editor_memo_lock_mismatch))
                        } else {
                            controller.setBusy(true)
                            finishWithHint(pin)
                        }
                    }
                )
            )
            controller = c
            presentPinScreen(c, modalCancel = cancelAction)
        }
        showStep(1, null)
    }

    /** 예전 방식(4자리 숫자가 아닌 긴 비밀번호 + 힌트) 입력 대화상자 — 키패드의 '긴 암호/문자 입력' 링크에서만 연다 */
    private fun showSetMemoPasswordDialog(d: Draft, onClose: () -> Unit = {}) {
        val isChange = !d.lockHash.isNullOrBlank()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
        }
        col.addView(
            tv(getString(R.string.editor_memo_lock_set_desc), 14f, pal.textSecondary).apply { setLineSpacing(0f, 1.2f) },
            lpMatch()
        )
        val pw1Pair = buildPasswordRow(getString(R.string.editor_memo_lock_new_hint))
        val pw2Pair = buildPasswordRow(getString(R.string.editor_memo_lock_confirm_hint))
        val pw1 = pw1Pair.second
        val pw2 = pw2Pair.second
        val hintEt = EditText(this).apply {
            hint = getString(R.string.editor_memo_lock_hint_hint)
            setHintTextColor(pal.textTertiary)
            setTextColor(pal.text)
            textSize = 16f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            background = rounded(pal.surface2, 12f, pal.border, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setText(d.lockHint ?: "")
        }
        col.addView(pw1Pair.first, lpMatch().also { it.topMargin = dp(12) })
        col.addView(pw2Pair.first, lpMatch().also { it.topMargin = dp(8) })
        col.addView(hintEt, lpMatch().also { it.topMargin = dp(8) })
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (isChange) R.string.editor_memo_lock_change else R.string.editor_memo_lock_set_title)
            .setView(col)
            .setPositiveButton(R.string.action_save, null)
            .setNegativeButton(R.string.common_cancel) { _, _ -> onClose() }
            .create()
        dlg.setOnCancelListener { onClose() }
        dlg.setOnShowListener {
            val okBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            okBtn.setOnClickListener {
                val p1 = pw1.text.toString()
                val p2 = pw2.text.toString()
                when {
                    !MemoLock.isValidPassword(p1) -> {
                        pw1.error = getString(R.string.editor_memo_lock_short)
                        pw1.requestFocus()
                    }
                    p1 != p2 -> {
                        pw2.error = getString(R.string.editor_memo_lock_mismatch)
                        pw2.requestFocus()
                    }
                    else -> {
                        okBtn.isEnabled = false
                        val hint = hintEt.text.toString()
                        worker.execute {
                            val fields = MemoLock.create(p1, hint, MemoLock.DEFAULT_ITERATIONS)
                            main.post {
                                // 대화상자 도중 다른 화면으로 갔으면 버림
                                d.lockSalt = fields.salt
                                d.lockHash = fields.hash
                                d.lockIterations = fields.iterations
                                d.lockHint = fields.hint
                                d.lockDigits = PinKeypad.formatOf(p1)
                                try {
                                    dlg.dismiss()
                                } catch (_: Throwable) {
                                }
                                if (currentScreen == SCREEN_EDITOR && draft === d) {
                                    renderEditorLockRow()
                                    showToast(R.string.editor_memo_lock_set_done)
                                }
                                onClose()
                            }
                        }
                    }
                }
            }
        }
        dlg.show()
        protectPasswordDialog(dlg)
        track(dlg)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildCard(m: MemoRecord): View {
        // v1.4.0: 메모 선택 모드 — 길게 누르면 시작, 탭으로 여러 개를 켜고 끈다
        val selecting = selectionMode == SELECT_MEMOS
        val picked = selecting && selectedMemoIds.contains(m.id)
        // v1.4.2: 카드와 📌 버튼 어디를 길게 눌러도 선택 모드가 시작되게 같은 동작을 쓴다
        // (예전에는 카드 오른쪽 📌 버튼이 터치를 가로채 길게 눌러도 아무 일도 일어나지 않았다)
        // v1.5.1: 길게 누른 뒤 끌면 순서 이동, 그냥 떼면 멀티 선택 (cardGestureListener 참고)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleBg(
                rounded(
                    if (picked) pal.chip else pal.surface,
                    16f,
                    if (picked) pal.accent else pal.border,
                    if (picked) 2f else 1f
                ),
                pal.ripple
            )
            setPadding(dp(14), dp(12), dp(8), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                when (selectionMode) {
                    SELECT_MEMOS -> toggleMemoSelection(m.id)
                    // v1.4.2: 카테고리 선택 중에는 메모를 열지 않고 선택만 유지한다
                    SELECT_TAGS -> {}
                    else -> {
                        clearSelectionState()
                        openMemo(m)
                    }
                }
            }
        }
        card.tag = m.id
        card.setOnTouchListener(cardGestureListener(card, m.id))

        // v1.4.0: 선택 모드에서는 왼쪽(왼손 엄지 쪽) 가장자리에 체크 배지
        if (selecting) {
            val badge = tv(
                if (picked) "✓" else "",
                15f,
                if (picked) pal.onAccent else pal.accent,
                true,
                Gravity.CENTER
            ).apply {
                background = rounded(if (picked) pal.accent else Color.TRANSPARENT, 13f, if (picked) null else pal.accent, 1.5f)
                if (picked) contentDescription = getString(R.string.quick_selected_desc)
            }
            card.addView(badge, LinearLayout.LayoutParams(dp(26), dp(26)).also { it.marginEnd = dp(10) })
        }

        // 썸네일: 잠긴 메모(비밀 메모 또는 개별 비밀번호)면 어떤 사진도 목록에 보여 주지 않는다 (v1.4.3: 규칙을 core 로 옮겨 단위 테스트로 고정)
        val cardPrivacy = MemoCardPrivacy.visibilityFor(m)
        val locked = cardPrivacy.showLockIcon
        // v1.5.0: 잠기지 않은 메모만 번역 표시 (잠긴·비밀 메모는 번역 캐시 조회조차 하지 않는다)
        val tr = if (!locked && prefs.autoTranslate) translator.cached(m, currentTargetLang()) else null
        if (!locked && m.photos.isNotEmpty()) {
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(pal.surface2, 12f)
                clipToOutline = true
                outlineProvider = roundOutline(12)
                contentDescription = getString(R.string.list_card_photos_desc, m.photos.size)
            }
            card.addView(iv, LinearLayout.LayoutParams(dp(68), dp(68)).also { it.marginEnd = dp(12) })
            loadThumbInto(m.photos.first().id, iv)
        }

        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val translatedTitle = if (tr != null && tr.titleTranslated && tr.title.isNotBlank()) tr.title else null
        val titleText = when {
            translatedTitle != null -> translatedTitle
            m.title.isBlank() -> getString(R.string.list_no_title)
            else -> m.title
        }

        // v1.4.7: 제목 바로 옆 아이콘 — 잠긴 메모에서도 아이콘은 제목의 일부로 보여 주고,
        // 본문·사진·설명·숨은 태그는 계속 완전히 숨긴다 (MemoCardPrivacy 그대로)
        val cardIcon = MemoIcons.display(m.icon)
        if (cardIcon.isNotEmpty()) {
            titleRow.addView(
                tv(cardIcon, 20f, pal.text, false, Gravity.CENTER).apply {
                    maxLines = 1
                    setPadding(0, 0, dp(6), 0)
                }
            )
        }
        // 제목: 조금 크고 굵게 (19sp bold)
        val titleView = tv(titleText, 19f, pal.text, true).apply {
            setTypeface(Typeface.DEFAULT_BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleRow.addView(titleView, LinearLayout.LayoutParams(0, WRAP, 1f))
        // v1.5.0: 번역해서 보여 주는 중이라는 작은 배지 (잠기지 않은 메모에만)
        if (tr != null && tr.anyTranslated && !locked) {
            titleRow.addView(
                tv(getString(R.string.translate_badge), 11f, pal.accent, true, Gravity.CENTER).apply {
                    background = rounded(pal.chip, 9f, pal.accent, 1f)
                    setPadding(dp(6), dp(1), dp(6), dp(1))
                    maxLines = 1
                },
                LinearLayout.LayoutParams(WRAP, WRAP).also { it.marginStart = dp(6) }
            )
        }
        if (locked) {
            // 잠긴 메모: 제목 + 자물쇠/열쇠 아이콘만 (개별 비밀번호면 🔑, 비밀 메모만이면 🔒)
            titleRow.addView(
                tv(cardPrivacy.lockIcon ?: MemoCardPrivacy.ICON_SECRET, 16f, pal.accent).apply {
                    contentDescription = getString(
                        if (m.hasIndividualLock) R.string.editor_memo_lock_row else R.string.editor_secret_checkbox
                    )
                    setPadding(dp(6), 0, dp(2), 0)
                }
            )
        }
        if (m.pinned) {
            titleRow.addView(tv("📌", 14f, pal.accent).apply { contentDescription = getString(R.string.list_pinned_badge) })
        }
        textCol.addView(titleRow, lpMatch())

        if (!locked) {
            // 본문: 보통 굵기(400) 16sp + 넉넉한 줄 간격
            val displayBody = if (tr != null && tr.bodyTranslated) tr.body else m.body
            val previewText = if (displayBody.isBlank()) getString(R.string.list_no_body) else displayBody.replace('\n', ' ')
            val preview = tv(previewText, 16f, pal.textSecondary, false).apply {
                setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dp(4).toFloat(), 1.12f)
            }
            textCol.addView(preview, lpMatch().also { it.topMargin = dp(4) })
        }

        // 저장 날짜·시간 (YYYY-MM-DD HH:mm) — 본문(또는 제목) 아래 보조 글씨
        val savedView = tv(getString(R.string.list_saved_at, formatDate(m.updatedAt)), 14f, pal.textSecondary, false).apply {
            setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
            maxLines = 1
        }
        textCol.addView(savedView, lpMatch().also { it.topMargin = dp(5) })

        if (!locked && (m.tags.isNotEmpty() || m.photos.isNotEmpty())) {
            val meta = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            if (m.tags.isNotEmpty()) {
                val tagText = tv(m.tags.joinToString(" ") { "#$it" }, 14f, pal.accent, true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                meta.addView(tagText, LinearLayout.LayoutParams(0, WRAP, 1f))
            } else {
                meta.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
            if (m.photos.isNotEmpty()) {
                meta.addView(
                    tv(getString(R.string.list_photo_count, m.photos.size), 14f, pal.textSecondary),
                    LinearLayout.LayoutParams(WRAP, WRAP).also { it.marginStart = dp(6) }
                )
            }
            textCol.addView(meta, lpMatch().also { it.topMargin = dp(4) })
        }

        card.addView(textCol, LinearLayout.LayoutParams(0, WRAP, 1f))

        val pinBtn = TextView(this).apply {
            text = "📌"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(if (m.pinned) pal.accent else pal.textTertiary)
            contentDescription = getString(
                if (m.pinned) R.string.list_pin_toggle_unpin_desc else R.string.list_pin_toggle_pin_desc
            )
            background = rippleBg(rounded(if (m.pinned) pal.chip else Color.TRANSPARENT, 12f), pal.ripple)
            if (selecting) {
                // 선택 중에는 고정을 바꾸지 않고 카드 아무 곳이나 눌러 선택을 토글한다
                isClickable = false
                isFocusable = false
                alpha = 0.3f
            } else {
                isClickable = true
                isFocusable = true
                setOnClickListener { togglePin(m) }
                // v1.5.1: 📌 버튼에서 길게 누른 뒤 끌어도 카드 전체가 순서 이동 / 그냥 떼면 멀티 선택
                setOnTouchListener(cardGestureListener(card, m.id))
            }
        }
        card.addView(pinBtn, LinearLayout.LayoutParams(dp(44), dp(44)).also { it.marginStart = dp(4) })

        // v1.5.3: 끌기 손잡이(⠿)를 카드 맨 오른쪽(📌 버튼 오른쪽)으로 옮겼다 — 누르는 즉시 끌어서 위/아래로 옮긴다
        // (길게 눌러 여러 개 선택하는 모드에서는 숨겨 ↑ ↓ 버튼과 역할이 겹치지 않게 한다)
        // 터치 영역은 그대로 40×44dp, 📌 버튼과는 8dp 간격(카드 오른쪽 여백 8dp)
        if (selectionMode == null) {
            val dragLocked = prefs.dragReorderLocked
            val handleEnabled = DragLockPolicy.handleEnabled(dragLocked)
            val handle = tv("⠿", 20f, pal.textTertiary, true, Gravity.CENTER).apply {
                contentDescription = getString(R.string.list_drag_handle_desc)
                // v1.5.6: 순서 잠금 중에는 ⠿ 손잡이를 흐리게(0.28f) 하고 드래그 터치를 받지 않는다
                alpha = DragLockPolicy.handleAlpha(dragLocked)
                if (handleEnabled) {
                    background = rippleBg(rounded(Color.TRANSPARENT, 10f), pal.ripple)
                    isClickable = true
                    isFocusable = true
                    setOnTouchListener(dragHandleListener(card, m.id))
                } else {
                    isClickable = false
                    isFocusable = false
                }
            }
            card.addView(handle, LinearLayout.LayoutParams(dp(40), dp(44)).also { it.marginStart = dp(8) })
        }
        return card
    }

    private fun togglePin(m: MemoRecord) {
        val updated = m.copy(pinned = !m.pinned)
        worker.execute {
            try {
                vault.saveMemo(updated)
            } catch (_: Throwable) {
            }
            main.post {
                val idx = memos.indexOfFirst { it.id == updated.id }
                if (idx >= 0) memos[idx] = updated
                // v1.5.1: 사용자 지정 순서가 있어도 📌 고정은 '맨 위에 고정' — 핀을 켜면 맨 위로 올려 저장한다
                if (updated.pinned) {
                    val full = MemoOrder.canonicalFullOrder(memos, memoOrder)
                    val next = MemoOrder.move(full, updated.id, 0)
                    if (next != full) {
                        memoOrder = next
                        persistMemoOrderAsync(next)
                    }
                }
                if (currentScreen == SCREEN_LIST) refreshList()
            }
        }
    }

    private fun formatDate(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))

    private fun loadThumbInto(photoId: String, target: ImageView) {
        thumbCache[photoId]?.let { bmp ->
            if (!bmp.isRecycled) {
                target.setImageBitmap(bmp)
                return
            }
        }
        val loadingKey = "${System.identityHashCode(target)}:$photoId"
        if (!thumbLoading.add(loadingKey)) return
        worker.execute {
            val bmp = try {
                val bytes = vault.readPhoto(photoId)
                PhotoProcessor.decodeThumb(bytes, THUMB_PX)
            } catch (_: Throwable) {
                null
            }
            main.post {
                thumbLoading.remove(loadingKey)
                if (bmp == null) return@post
                if (!Session.unlocked) {
                    bmp.recycle()
                    return@post
                }
                val cached = thumbCache[photoId]
                if (cached == null || cached.isRecycled) {
                    thumbCache[photoId] = bmp
                } else {
                    bmp.recycle()
                }
                val toShow = thumbCache[photoId]
                if (toShow != null && !toShow.isRecycled) target.setImageBitmap(toShow)
            }
        }
    }

    private fun safeDeletePhotoAsync(photoId: String) {
        worker.execute {
            try {
                vault.deletePhoto(photoId)
            } catch (_: Throwable) {
            }
        }
    }

    // ---------------------------------------------------------------- editor

    private fun signature(
        title: String, body: String, tagsText: String, pinned: Boolean, isSecret: Boolean, photoIds: List<String>,
        lockSalt: String? = null, lockHash: String? = null, lockIterations: Int = 0, lockHint: String? = null,
        lockDigits: Int = PinKeypad.FORMAT_UNKNOWN, icon: String = ""
    ): String =
        "$title\u0000$body\u0000$tagsText\u0000$pinned\u0000$isSecret\u0000${photoIds.joinToString(",")}\u0000$lockSalt\u0000$lockHash\u0000$lockIterations\u0000$lockHint\u0000$lockDigits\u0000$icon"

    private fun openNewMemo(prefillTags: List<String> = emptyList()) {
        clearSelectionState()
        dismissSnackbar()
        pendingNewMemoGroupId = null
        val now = System.currentTimeMillis()
        // v1.4.4: 그룹 폴더 안에서 시작한 새 메모는 그룹 대표 태그가 미리 붙어 저장되자마자 그 폴더 안에 들어간다
        val initialTags = TagGroups.normalizeTags(prefillTags).joinToString(", ")
        draft = Draft(
            id = UUID.randomUUID().toString(),
            createdAt = now,
            updatedAt = now,
            isNew = true,
            title = "", body = "", tagsText = initialTags, pinned = false, isSecret = false,
            photos = mutableListOf(),
            originalPhotoIds = emptySet(),
            originalSignature = signature("", "", initialTags, false, false, emptyList())
        )
        showEditor()
    }

    private fun openMemo(m: MemoRecord) {
        clearSelectionState()
        dismissSnackbar()
        pendingNewMemoGroupId = null
        // 잠긴 메모(개별 비밀번호 또는 비밀 메모)는 10분 빠른 확인 중이 아니면 먼저 확인한다
        if (m.isLocked && !isQuickUnlocked()) {
            var record = m
            showMemoUnlockDialog(
                record,
                allowMasterSwitch = m.hasIndividualLock && PinHasher.decode(prefs.pinHash) != null,
                onFormatLearned = { fmt ->
                    rememberMemoLockFormat(record, fmt)
                    record = record.copy(lockDigits = fmt)
                }
            ) {
                openMemoUnlocked(record)
            }
            return
        }
        openMemoUnlocked(m)
    }

    private fun openMemoUnlocked(m: MemoRecord) {
        val tagsText = m.tags.joinToString(", ")
        val photos = m.photos.map { DraftPhoto(it.id, it.fileName, it.caption, false) }.toMutableList()
        draft = Draft(
            id = m.id,
            createdAt = m.createdAt,
            updatedAt = m.updatedAt,
            isNew = false,
            title = m.title, body = m.body, tagsText = tagsText, pinned = m.pinned, isSecret = m.isSecret,
            photos = photos,
            originalPhotoIds = m.photoIds.toSet(),
            originalSignature = signature(
                m.title, m.body, tagsText, m.pinned, m.isSecret, m.photoIds,
                m.lockSalt, m.lockHash, m.lockIterations, m.lockHint, m.lockDigits, MemoIcons.sanitize(m.icon)
            ),
            lockSalt = m.lockSalt,
            lockHash = m.lockHash,
            lockIterations = m.lockIterations,
            lockHint = m.lockHint,
            lockDigits = m.lockDigits,
            icon = MemoIcons.sanitize(m.icon)
        )
        showEditor()
    }

    /**
     * v1.4.5: 편집기 스크롤을 제목 맨 위(0, 0)로 되돌린다.
     * delayMs 뒤에 움직이고, 그 사이에 다시 불리면 마지막 예약만 실행된다.
     */
    private fun scheduleEditorScrollToTop(delayMs: Long = 0L, smooth: Boolean = true) {
        val sc = editorScroll ?: return
        val token = ++scrollTopToken
        sc.guardAutoScroll(1200L)
        val run = Runnable {
            if (token != scrollTopToken) return@Runnable
            if (currentScreen != SCREEN_EDITOR || editorScroll !== sc) return@Runnable
            sc.guardAutoScroll(1200L)
            if (smooth) sc.smoothScrollTo(0, 0) else sc.scrollTo(0, 0)
        }
        if (delayMs > 0L) main.postDelayed(run, delayMs) else main.post(run)
    }

    /**
     * v1.4.5: 붙여넣기 메뉴와 큰 글자 삽입을 감지해 제목 맨 위로 스크롤한다.
     * 손으로 한 글자씩 치는 입력은 건드리지 않는다 (ScrollToTopPolicy).
     */
    private fun installScrollToTopWatchers(et: PasteAwareEditText) {
        et.onPasteAction = {
            editorHadInsert = true
            scheduleEditorScrollToTop(ScrollToTopPolicy.SETTLE_DELAY_MS)
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                // v1.5.0: 번역 보기↔원본 보기 전환처럼 프로그램이 넣은 글은 스크롤 규칙에서 제외
                if (programmaticEditorSet) return
                if (count <= 0) return
                editorHadInsert = true
                val inserted = if (s != null && start >= 0 && start + count <= s.length) {
                    s.subSequence(start, start + count)
                } else null
                if (ScrollToTopPolicy.shouldScrollOnInsert(inserted)) {
                    scheduleEditorScrollToTop(ScrollToTopPolicy.SETTLE_DELAY_MS)
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun showEditor() {
        val d = draft ?: run { showList(); return }
        rememberListScroll()
        currentScreen = SCREEN_EDITOR
        clearModalPinState()
        screenHost.removeAllViews()
        // v1.4.5: 이전 편집기의 예약된 스크롤은 무효화하고, 열 때는 항상 제목 맨 위에서 시작한다
        scrollTopToken++
        editorScroll = null
        editorHadInsert = false
        // v1.5.0: 온디바이스 번역 상태 초기화 — 잠긴·비밀 메모와 새 메모는 번역 대상이 아니다
        editorBannerRow = null; editorBannerLabel = null; editorTogglePill = null
        listTranslationStatus = null
        settingsTranslationStatus = null
        editorTranslation = null
        editorShowingTranslation = false
        programmaticEditorSet = false
        editorOriginalTitle = d.title
        editorOriginalBody = d.body
        val editorTargetLang = currentTargetLang()
        editorTranslationEligible = !d.isNew && !isDraftLocked(d) && prefs.autoTranslate &&
            (TranslationPolicy.shouldTranslateField(d.title, editorTargetLang) || TranslationPolicy.shouldTranslateField(d.body, editorTargetLang))
        editorTranslationKey = if (editorTranslationEligible) TranslationPolicy.cacheKey(d.id, d.updatedAt, editorTargetLang) else null

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(pal.bg) }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(6))
        }
        val backBtn = iconBtn("←", getString(R.string.common_back))
        backBtn.setOnClickListener { requestEditorBack() }
        header.addView(backBtn, square(dp(46)))
        // v1.4.6: '↑ 맨 위' 알약은 편집기 상단 막대(← 바로 옆, 왼손이 편한 왼쪽)에 항상 보인다.
        // 스크롤 위치·키보드 상태와 상관없이, 저장하기 전에도 언제든 누를 수 있다.
        // 상단 막대는 소프트 키보드·IME 띠·플로팅 도구막대가 절대 가리지 못한다.
        val topBtn = TextView(this).apply {
            text = getString(R.string.editor_scroll_top_btn)
            contentDescription = getString(R.string.editor_scroll_top_desc)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(pal.accent)
            gravity = Gravity.CENTER
            background = rippleBg(rounded(pal.surface2, 18f, pal.accent, 1.5f), pal.ripple)
            setPadding(dp(12), 0, dp(12), 0)
            minHeight = dp(40)
            minWidth = dp(44)
            isClickable = true
            isFocusable = false // 포커스를 뺏지 않아 키보드·커서·저장 전 편집 내용이 그대로 유지된다
            setOnClickListener { scrollToEditorTop(smooth = true) }
        }
        header.addView(topBtn, LinearLayout.LayoutParams(WRAP, dp(40)).also { it.marginStart = dp(4) })
        header.addView(
            tv(getString(if (d.isNew) R.string.editor_title_new else R.string.editor_title_edit), 21f, pal.text, true),
            LinearLayout.LayoutParams(0, WRAP, 1f).also { it.marginStart = dp(6) }
        )
        if (!d.isNew) {
            val delBtn = iconBtn("🗑", getString(R.string.editor_delete))
            delBtn.setOnClickListener { confirmDeleteMemo(d) }
            header.addView(delBtn, square(dp(46)))
        }
        root.addView(header)

        // v1.5.0: 번역 표시 중 안내 배너 — 상단 막대 바로 아래, 왼쪽 정렬 '원본 보기 / 번역 보기' 알약
        val translationBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(pal.surface2, 12f, pal.border, 1f)
            setPadding(dp(12), dp(7), dp(10), dp(7))
            visibility = View.GONE
        }
        val bannerLabel = tv("", 13.5f, pal.textSecondary, true)
        translationBanner.addView(bannerLabel, LinearLayout.LayoutParams(0, WRAP, 1f))
        val togglePill = tv(getString(R.string.translate_toggle_view_original), 13.5f, pal.accent, true, Gravity.CENTER).apply {
            background = rippleBg(rounded(pal.surface, 12f, pal.accent, 1.5f), pal.ripple)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            minHeight = dp(36)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { onEditorTranslationToggleClick() }
        }
        translationBanner.addView(togglePill, lpWrap().also { it.marginStart = dp(8) })
        root.addView(translationBanner, lpMatch().also { it.setMargins(dp(16), 0, dp(16), dp(4)) })
        editorBannerRow = translationBanner
        editorBannerLabel = bannerLabel
        editorTogglePill = togglePill

        val scroll = TopGuardScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(16))
        }

        // 제목 입력: 22sp 굵게
        val titleEt = PasteAwareEditText(this).apply {
            hint = getString(R.string.editor_title_hint)
            setHintTextColor(pal.textTertiary)
            setTextColor(pal.text)
            textSize = 22f
            setTypeface(Typeface.DEFAULT_BOLD)
            isSingleLine = true
            background = rounded(pal.surface, 14f, pal.border, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setText(d.title)
            setSelection(text.length)
        }
        installScrollToTopWatchers(titleEt)
        // v1.4.7: 제목 입력칸 왼쪽의 44×44 아이콘 칩 — 누르면 1탭 아이콘 선택 창이 열린다
        val iconChip = TextView(this).apply {
            textSize = 22f
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { showIconPicker() }
        }
        editorIconBtn = iconChip
        renderEditorIcon()
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(iconChip, LinearLayout.LayoutParams(dp(44), dp(44)))
        titleRow.addView(titleEt, LinearLayout.LayoutParams(0, WRAP, 1f).also { it.marginStart = dp(8) })
        content.addView(titleRow, lpMatch())

        // 본문 입력: 보통 굵기(400) 16sp + 넉넉한 줄 간격
        val bodyEt = PasteAwareEditText(this).apply {
            hint = getString(R.string.editor_body_hint)
            setHintTextColor(pal.textTertiary)
            setTextColor(pal.text)
            textSize = 16f
            setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
            gravity = Gravity.TOP
            minLines = 6
            background = rounded(pal.surface, 14f, pal.border, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setLineSpacing(dp(6).toFloat(), 1.15f)
            setText(d.body)
        }
        installScrollToTopWatchers(bodyEt)
        content.addView(bodyEt, lpMatch().also { it.topMargin = dp(10) })

        val tagsEt = PasteAwareEditText(this).apply {
            hint = getString(R.string.editor_tags_hint)
            setHintTextColor(pal.textTertiary)
            setTextColor(pal.text)
            textSize = 16f
            setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
            isSingleLine = true
            background = rounded(pal.surface, 14f, pal.border, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setText(d.tagsText)
        }
        installScrollToTopWatchers(tagsEt)
        content.addView(tagsEt, lpMatch().also { it.topMargin = dp(10) })

        // 만든 날 / 저장일 (YYYY-MM-DD HH:mm)
        val dateText = if (d.isNew) {
            getString(R.string.editor_meta_new)
        } else {
            getString(R.string.editor_meta_created, formatDate(d.createdAt)) + "  ·  " +
                getString(R.string.editor_meta_updated, formatDate(d.updatedAt))
        }
        val dateRow = tv(dateText, 13.5f, pal.textSecondary, false).apply {
            setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
            setLineSpacing(dp(2).toFloat(), 1.1f)
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        content.addView(dateRow, lpMatch().also { it.topMargin = dp(8) })

        val pinSwitch = Switch(this).apply {
            text = getString(R.string.editor_pin_checkbox)
            textSize = 16f
            setTextColor(pal.text)
            isChecked = d.pinned
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        content.addView(pinSwitch, lpMatch().also { it.topMargin = dp(4) })

        val secretSwitch = Switch(this).apply {
            text = getString(R.string.editor_secret_checkbox)
            textSize = 16f
            setTextColor(pal.text)
            isChecked = d.isSecret
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        secretSwitch.setOnCheckedChangeListener { sw, checked ->
            // v1.5.0: 비밀 메모로 바꿀 때는 번역 보기에서 원본 보기로 돌아간다 (원본을 확인하고 저장)
            if (checked && editorShowingTranslation) showOriginalEditorView()
            // 앱 기본 PIN 없이 비밀 메모를 켜면 나중에 열 방법이 없으므로 그 자리에서 PIN 을 만들게 안내한다
            if (checked && PinHasher.decode(prefs.pinHash) == null) {
                sw.isChecked = false
                val dlg = AlertDialog.Builder(this)
                    .setTitle(R.string.editor_secret_need_pin_title)
                    .setMessage(R.string.editor_secret_need_pin_msg)
                    .setPositiveButton(R.string.editor_secret_need_pin_confirm) { _, _ ->
                        showCreateMasterPinFlow(
                            restore = {
                                if (currentScreen == SCREEN_EDITOR && draft != null) {
                                    collectEditorIntoDraft()
                                    showEditor()
                                } else {
                                    showList()
                                }
                            }
                        ) { ok ->
                            if (ok && currentScreen == SCREEN_EDITOR && draft != null) {
                                editorSecretSwitch?.isChecked = true
                            }
                        }
                    }
                    .setNegativeButton(R.string.common_cancel, null)
                    .create()
                dlg.show()
                track(dlg)
            }
        }
        content.addView(secretSwitch, lpMatch())

        // v1.1.0: 이 메모만의 개별 비밀번호 설정/변경/해제 (왼쪽 정렬 행)
        val lockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleBg(rounded(pal.surface, 14f, pal.border, 1f), pal.ripple)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { onEditorLockRowClick() }
        }
        lockRow.addView(
            tv(getString(R.string.editor_memo_lock_row), 16f, pal.text, true),
            LinearLayout.LayoutParams(0, WRAP, 1f).also { it.marginEnd = dp(8) }
        )
        val lockValue = tv("", 15f, pal.accent, true).apply { setPadding(dp(4), 0, dp(8), 0) }
        lockRow.addView(lockValue)
        lockRow.addView(tv("›", 22f, pal.textTertiary))
        content.addView(lockRow, lpMatch().also { it.topMargin = dp(8) })

        // 사진: 메모 본문 안에 인라인으로 사진 + 설명 입력란
        val photosHeader = tv("", 16f, pal.text, true)
        content.addView(photosHeader, lpMatch().also { it.topMargin = dp(10) })

        val photosContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(photosContainer, lpMatch())

        val addPhotoBtn = btn(
            getString(R.string.editor_add_photo),
            rippleBg(rounded(pal.surface2, 12f, pal.accent, 1.5f), pal.ripple),
            pal.accent, 16f, 46
        ).apply {
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { startPhotoPicker() }
        }
        content.addView(addPhotoBtn, LinearLayout.LayoutParams(WRAP, dp(46)).also { it.topMargin = dp(6) })

        val note = tv(getString(R.string.editor_privacy_note), 13f, pal.textTertiary).apply { setLineSpacing(0f, 1.2f) }
        content.addView(note, lpMatch().also { it.topMargin = dp(14) })

        scroll.addView(content, ViewGroup.LayoutParams(MATCH, WRAP))
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // 하단: 저장(왼쪽, 큰 버튼) + 취소(오른쪽)
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(14))
        }
        val saveBtn = btn(
            getString(R.string.action_save),
            rippleBg(rounded(pal.accent, 16f), rippleOnAccent()),
            pal.onAccent, 19f, 56
        ).apply { setOnClickListener { saveEditor() } }
        bottom.addView(saveBtn, LinearLayout.LayoutParams(0, dp(56), 1f))
        val cancelBtn = btn(
            getString(R.string.editor_cancel),
            rippleBg(rounded(pal.surface2, 16f, pal.border, 1f), pal.ripple),
            pal.text, 17f, 56
        ).apply {
            setPadding(dp(20), 0, dp(20), 0)
            setOnClickListener { requestEditorBack() }
        }
        bottom.addView(cancelBtn, LinearLayout.LayoutParams(WRAP, dp(56)).also { it.marginStart = dp(10) })
        root.addView(bottom)

        // v1.4.6: 떠 있던 '↑ 맨 위' 알약(240dp 문턱·맨 위에서 자동 숨김)은 없앴다.
        // 이제 '↑ 맨 위' 는 위 상단 막대에 항상 떠 있어 본문을 가리지도, 중복되지도 않는다.
        // 편집기를 FrameLayout 으로 감싸 키보드가 닫힐 때(IME 인셋 변화)를 감지한다
        val frame = FrameLayout(this).apply {
            setBackgroundColor(pal.bg)
            isFocusableInTouchMode = true
        }
        frame.addView(root, FrameLayout.LayoutParams(MATCH, MATCH))

        // v1.4.5: 키보드가 닫혔을 때 — 그 사이에 내용을 넣은 적이 있으면 제목 맨 위로
        var imeWasVisible = false
        frame.setOnApplyWindowInsetsListener { _, insets ->
            val imeVisible = insets.isVisible(WindowInsets.Type.ime())
            if (imeWasVisible && !imeVisible && currentScreen == SCREEN_EDITOR &&
                ScrollToTopPolicy.shouldScrollOnKeyboardClose(editorHadInsert)
            ) {
                editorHadInsert = false
                scheduleEditorScrollToTop(0L)
            }
            imeWasVisible = imeVisible
            insets
        }

        screenHost.addView(frame)
        frame.requestFocus()

        editorScroll = scroll
        editorTitleEt = titleEt
        editorBodyEt = bodyEt
        editorTagsEt = tagsEt
        editorPinSwitch = pinSwitch
        editorSecretSwitch = secretSwitch
        editorLockValue = lockValue
        editorPhotosHeader = photosHeader
        editorPhotosContainer = photosContainer
        editorSaveBtn = saveBtn
        renderEditorPhotos()
        renderEditorLockRow()
        initEditorTranslation()

        // v1.4.5: 편집기를 열면 항상 제목 맨 위(0, 0) — 본문 커서·자동 포커스가 아래로 끌어내리지 못하게 가드
        scroll.guardAutoScroll(1200L)
        scroll.post {
            if (editorScroll !== scroll || currentScreen != SCREEN_EDITOR) return@post
            scroll.guardAutoScroll(1200L)
            scroll.scrollTo(0, 0)
        }
    }

    // ---------------------------------------------------------------- on-device translation (v1.5.0)

    /** 현재 앱 언어 설정에 맞는 번역 대상 언어("ko"|"ja"|"en") */
    private fun currentTargetLang(): String {
        val sys = try {
            resources.configuration.locales[0]?.language
        } catch (_: Throwable) {
            null
        }
        return TranslationPolicy.targetLangForApp(prefs.appLanguage, sys)
    }

    /** 자동 번역이 켜져 있으면 잠기지 않은 모든 메모를 현재 대상 언어로 준비 (백그라운드) */
    private fun warmUpTranslations() {
        if (!::prefs.isInitialized || !::translator.isInitialized) return
        if (!prefs.autoTranslate) {
            renderTranslationStatus()
            return
        }
        val target = currentTargetLang()
        for (m in memos) {
            if (m.isLocked) continue
            if (TranslationPolicy.shouldAutoTranslate(m, true, target)) translator.requestMemo(m, target)
        }
        renderTranslationStatus()
    }

    /** 번역이 끝날 때마다 목록을 매번 다시 그리지 않도록 살짝 모아서 한 번만 갱신 */
    private fun scheduleTranslationUiRefresh() {
        main.removeCallbacks(translationRefreshRunnable)
        main.postDelayed(translationRefreshRunnable, 60L)
    }

    private fun translationStatusText(): String? {
        val st = translator.status()
        return when {
            st.error -> getString(R.string.translate_status_download_failed)
            st.downloading -> getString(R.string.translate_status_downloading)
            st.working -> getString(R.string.translate_status_working, st.pending)
            else -> null
        }
    }

    /** 목록·설정의 번역 상태 한 줄과 편집기 배너를 현재 상태에 맞춘다 */
    private fun renderTranslationStatus() {
        if (!::prefs.isInitialized || !::translator.isInitialized) return
        val text = translationStatusText()
        for (v in listOfNotNull(listTranslationStatus, settingsTranslationStatus)) {
            if (text == null) {
                v.visibility = View.GONE
            } else {
                v.text = text
                v.visibility = View.VISIBLE
                v.setOnClickListener {
                    translator.retryFailed()
                    warmUpTranslations()
                    if (currentScreen == SCREEN_EDITOR) requestEditorTranslation(force = true)
                }
            }
        }
        updateEditorTranslationBanner()
    }

    /** 편집기를 열 때: 캐시된 번역이 있으면 바로 번역 보기, 없으면 원본 편집 상태로 두고 요청 */
    private fun initEditorTranslation() {
        val d = draft ?: return
        val row = editorBannerRow ?: return
        row.visibility = View.GONE
        if (!editorTranslationEligible) return
        val key = editorTranslationKey ?: return
        val cached = translator.cachedByKey(key)
        if (cached != null) {
            if (cached.sourceTitle == d.title && cached.sourceBody == d.body) {
                showTranslatedEditorView(cached)
            } else {
                // 저장된 원본과 다른 글이면(편집 중) 번역 보기를 쓰지 않는다 — 저장 후 번역
                editorTranslationEligible = false
                row.visibility = View.GONE
            }
            return
        }
        editorTranslation = null
        updateEditorTranslationBanner()
        translator.requestTexts(d.id, d.updatedAt, currentTargetLang(), d.title, d.body, force = false)
        updateEditorTranslationBanner()
    }

    /** 번역 결과가 도착했을 때 — 사용자가 원본을 고치지 않았으면 번역 보기로 바꿔 준다 */
    private fun onEditorTranslationReady() {
        if (currentScreen != SCREEN_EDITOR) {
            updateEditorTranslationBanner()
            return
        }
        val key = editorTranslationKey
        if (key == null || !editorTranslationEligible) return
        val tr = translator.cachedByKey(key)
        if (tr != null) {
            editorTranslation = tr
            if (!editorShowingTranslation) {
                val titleNow = editorTitleEt?.text?.toString()
                val bodyNow = editorBodyEt?.text?.toString()
                if (titleNow == tr.sourceTitle && bodyNow == tr.sourceBody) {
                    showTranslatedEditorView(tr)
                    return
                }
            }
        }
        updateEditorTranslationBanner()
    }

    private fun requestEditorTranslation(force: Boolean) {
        val d = draft ?: return
        if (!editorTranslationEligible) return
        // 저장 전에 원본 글을 고쳤다면 저장 후에 번역한다 (저장된 원본과 다른 글을 캐시에 넣지 않음)
        if (d.title != editorOriginalTitle || d.body != editorOriginalBody) {
            showToast(R.string.translate_save_first_toast)
            updateEditorTranslationBanner()
            return
        }
        translator.requestTexts(d.id, d.updatedAt, currentTargetLang(), d.title, d.body, force = force)
        updateEditorTranslationBanner()
    }

    /** 편집기 상단 배너 문구·알약 표시를 현재 상태에 맞춘다 */
    private fun updateEditorTranslationBanner() {
        if (currentScreen != SCREEN_EDITOR) return
        val row = editorBannerRow ?: return
        val label = editorBannerLabel ?: return
        val pill = editorTogglePill ?: return
        if (!editorTranslationEligible) {
            row.visibility = View.GONE
            return
        }
        row.visibility = View.VISIBLE
        label.setTextColor(pal.textSecondary)
        val tr = editorTranslation
        if (tr != null) {
            pill.visibility = View.VISIBLE
            if (editorShowingTranslation) {
                label.text = getString(R.string.translate_banner_viewing)
                pill.text = getString(R.string.translate_toggle_view_original)
            } else {
                label.text = getString(R.string.translate_banner_original)
                pill.text = getString(R.string.translate_toggle_view_translation)
            }
        } else {
            val st = translator.status()
            when {
                st.error -> {
                    label.text = getString(R.string.translate_banner_failed)
                    pill.text = getString(R.string.translate_toggle_retry)
                    pill.visibility = View.VISIBLE
                }
                st.downloading -> {
                    label.text = getString(R.string.translate_banner_pending_download)
                    pill.visibility = View.GONE
                }
                else -> {
                    label.text = getString(R.string.translate_banner_pending)
                    pill.visibility = View.GONE
                }
            }
        }
    }

    private fun onEditorTranslationToggleClick() {
        val d = draft ?: return
        if (editorShowingTranslation) {
            showOriginalEditorView()
            return
        }
        collectEditorIntoDraft()
        val tr = editorTranslation
        if (tr != null) {
            if (d.title != tr.sourceTitle || d.body != tr.sourceBody) {
                showToast(R.string.translate_save_first_toast)
                return
            }
            showTranslatedEditorView(tr)
        } else {
            translator.retryFailed()
            requestEditorTranslation(force = true)
        }
    }

    /** 번역문을 편집기 입력칸에 보여 준다 — 읽기 전용, 저장은 항상 원본(d.title/body)을 쓴다 */
    private fun showTranslatedEditorView(tr: OnDeviceTranslatorManager.TranslatedMemo) {
        val d = draft ?: return
        if (!editorShowingTranslation) collectEditorIntoDraft()
        editorTranslation = tr
        editorShowingTranslation = true
        setEditorTextEditable(false)
        programmaticEditorSet = true
        editorTitleEt?.setText(tr.displayTitle(d.title))
        editorBodyEt?.setText(tr.displayBody(d.body))
        programmaticEditorSet = false
        editorHadInsert = false
        updateEditorTranslationBanner()
    }

    /** 원본 보기 — 편집 가능한 원본 글로 돌아간다 */
    private fun showOriginalEditorView() {
        val d = draft ?: return
        editorShowingTranslation = false
        setEditorTextEditable(true)
        programmaticEditorSet = true
        editorTitleEt?.setText(d.title)
        editorBodyEt?.setText(d.body)
        programmaticEditorSet = false
        updateEditorTranslationBanner()
    }

    private fun setEditorTextEditable(editable: Boolean) {
        for (et in listOfNotNull(editorTitleEt, editorBodyEt)) {
            et.isEnabled = editable
            et.isFocusable = editable
            et.isFocusableInTouchMode = editable
            et.setCursorVisible(editable)
            et.setTextColor(pal.text)
            et.setHintTextColor(pal.textTertiary)
            et.alpha = 1f
        }
    }

    /** v1.4.5: 편집기 스크롤을 제목 맨 위로 — 잠깐 가드해서 커서가 다시 아래로 끌어내리지 못하게 */
    private fun scrollToEditorTop(smooth: Boolean) {
        val sc = editorScroll ?: return
        scrollTopToken++
        sc.guardAutoScroll(1200L)
        if (smooth) sc.smoothScrollTo(0, 0) else sc.scrollTo(0, 0)
    }

    private fun renderEditorLockRow() {
        val d = draft ?: return
        val has = !d.lockHash.isNullOrBlank()
        editorLockValue?.text = getString(if (has) R.string.editor_memo_lock_on else R.string.editor_memo_lock_off)
        editorLockValue?.setTextColor(if (has) pal.accent else pal.textTertiary)
    }

    /** v1.4.7: 지금 고를 수 있는 아이콘 목록 — 내장 + GitHub 에서 받아 둔 아이콘 (오프라인에서도 내장은 항상 있음) */
    private fun currentIconList(): List<String> {
        if (remoteIcons == null) {
            remoteIcons = RemoteIcons.parse(prefs.remoteIconsJson) ?: emptyList()
        }
        return RemoteIcons.merge(MemoIcons.CURATED, remoteIcons)
    }

    /**
     * v1.4.7: GitHub 에서 받은 아이콘 목록을 기기에 저장하고 결과 문구를 돌려준다.
     * '새 아이콘' 은 이전에 고를 수 있던 목록(내장 + 이전에 받아 둔 것)에 없던 아이콘 수.
     */
    private fun applyRemoteIcons(remote: List<String>): String {
        if (remoteIcons == null) {
            remoteIcons = RemoteIcons.parse(prefs.remoteIconsJson) ?: emptyList()
        }
        val before = RemoteIcons.merge(MemoIcons.CURATED, remoteIcons).toSet()
        val merged = RemoteIcons.merge(MemoIcons.CURATED, remote)
        val added = merged.count { it !in before }
        remoteIcons = remote
        prefs.remoteIconsJson = RemoteIcons.encode(remote)
        return if (added > 0) getString(R.string.icons_refreshed_new, merged.size, added)
        else getString(R.string.icons_refreshed_up_to_date, merged.size)
    }

    /** v1.4.7: 편집기 아이콘 칩 모양 — 아이콘이 있으면 진하게, 없으면 흐린 '+'(누르면 선택) */
    private fun renderEditorIcon() {
        val chip = editorIconBtn ?: return
        val icon = MemoIcons.display(draft?.icon)
        val desc = getString(R.string.editor_icon_btn_desc)
        if (icon.isNotEmpty()) {
            chip.text = icon
            chip.setTextColor(pal.text)
            chip.background = rippleBg(rounded(pal.surface2, 14f, pal.accent, 1.5f), pal.ripple)
            chip.contentDescription = "$desc · $icon"
        } else {
            chip.text = "+"
            chip.setTextColor(pal.textTertiary)
            chip.background = rippleBg(rounded(pal.surface, 14f, pal.border, 1f), pal.ripple)
            chip.contentDescription = desc
        }
    }

    /**
     * v1.4.7: 아이콘 선택 창 — 기본 아이콘 32개를 4열 격자로 보여 주고, 하나를 누르면 바로 적용하고 닫힌다.
     * 맨 위 '없음'을 누르면 아이콘을 지운다. 아이콘을 바꾸면 편집기 서명이 달라져
     * 저장하지 않고 나가려 할 때 '편집 취소' 확인이 뜨고, '저장'을 누르면 메모와 함께 암호화 저장된다.
     */
    private fun showIconPicker() {
        val d = draft ?: return
        val current = MemoIcons.display(d.icon)

        // v1.4.7: 아이콘 목록 — 내장 32개 + GitHub 에서 받아 둔 아이콘 (오프라인에서도 내장은 항상 보인다)
        val iconList = currentIconList()

        fun applyIcon(next: String) {
            collectEditorIntoDraft()
            d.icon = MemoIcons.sanitize(next)
            renderEditorIcon()
            hapticConfirm()
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(4))
        }
        val dlgRef = arrayOfNulls<AlertDialog>(1)
        val noneSelected = current.isEmpty()
        val noneBtn = btn(
            getString(R.string.icon_picker_none),
            rippleBg(
                rounded(if (noneSelected) pal.accent else pal.surface2, 12f, if (noneSelected) null else pal.border, 1f),
                if (noneSelected) rippleOnAccent() else pal.ripple
            ),
            if (noneSelected) pal.onAccent else pal.text, 15f, 44
        ).apply {
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener {
                applyIcon("")
                try {
                    dlgRef[0]?.dismiss()
                } catch (_: Throwable) {
                }
            }
        }
        // v1.4.7: GitHub 아이콘 목록 새로고침 '↻' — 사용자가 직접 누를 때만 내려받는다 (보내는 것은 GET 뿐)
        lateinit var refreshBtn: TextView
        refreshBtn = tv("↻", 22f, pal.accent, true, Gravity.CENTER).apply {
            contentDescription = getString(R.string.icons_refresh_btn_desc)
            background = rippleBg(rounded(pal.surface2, 12f, pal.accent, 1.5f), pal.ripple)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (iconsRefreshInProgress) return@setOnClickListener
                iconsRefreshInProgress = true
                refreshBtn.isEnabled = false
                refreshBtn.alpha = 0.5f
                refreshBtn.text = "…"
                AppUpdateManager.fetchIcons { remote, err ->
                    iconsRefreshInProgress = false
                    if (isFinishing) return@fetchIcons
                    if (remote != null) {
                        showToast(applyRemoteIcons(remote))
                        try {
                            dlgRef[0]?.dismiss()
                        } catch (_: Throwable) {
                        }
                        if (currentScreen == SCREEN_EDITOR && draft === d) showIconPicker()
                    } else {
                        refreshBtn.isEnabled = true
                        refreshBtn.alpha = 1f
                        refreshBtn.text = "↻"
                        showToast(getString(R.string.icons_refresh_failed, err ?: "error"))
                    }
                }
            }
        }
        val pickerHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pickerHeader.addView(noneBtn, LinearLayout.LayoutParams(0, dp(44), 1f))
        pickerHeader.addView(refreshBtn, LinearLayout.LayoutParams(dp(44), dp(44)).also { it.marginStart = dp(6) })
        col.addView(pickerHeader, lpMatch())

        val icons = iconList
        val columns = 4
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var row: LinearLayout? = null
        for ((i, icon) in icons.withIndex()) {
            if (i % columns == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(row, lpMatch())
            }
            val selected = icon == current
            val cell = TextView(this).apply {
                text = icon
                textSize = 24f
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                background = rippleBg(
                    rounded(if (selected) pal.accent else pal.surface2, 12f, if (selected) null else pal.border, 1f),
                    if (selected) rippleOnAccent() else pal.ripple
                )
                setOnClickListener {
                    applyIcon(icon)
                    try {
                        dlgRef[0]?.dismiss()
                    } catch (_: Throwable) {
                    }
                }
            }
            row!!.addView(
                cell,
                LinearLayout.LayoutParams(0, dp(52), 1f).also { it.setMargins(dp(3), dp(3), dp(3), dp(3)) }
            )
        }
        val remainder = icons.size % columns
        if (row != null && remainder != 0) {
            repeat(columns - remainder) {
                row!!.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
        }
        val scroll = MaxHeightScrollView(this).apply {
            maxHeight = dp(360)
            addView(grid, ViewGroup.LayoutParams(MATCH, WRAP))
        }
        col.addView(scroll, lpMatch().also { it.topMargin = dp(8) })

        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.icon_picker_title)
            .setView(col)
            .setNegativeButton(R.string.common_close, null)
            .create()
        dlgRef[0] = dlg
        dlg.setOnDismissListener { shownDialogs.remove(dlg) }
        dlg.show()
        shownDialogs.add(dlg)
    }

    private fun renderEditorPhotos() {
        val d = draft ?: return
        val container = editorPhotosContainer ?: return
        editorPhotosHeader?.text = getString(R.string.editor_photos_header, d.photos.size)
        editorPhotosHeader?.visibility = if (d.photos.isEmpty()) View.GONE else View.VISIBLE
        container.removeAllViews()

        d.photos.forEachIndexed { index, photo ->
            val block = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(pal.surface, 16f, pal.border, 1f)
                setPadding(dp(10), dp(10), dp(10), dp(10))
            }

            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(pal.surface2, 12f)
                clipToOutline = true
                outlineProvider = roundOutline(12)
                contentDescription = getString(R.string.list_card_photos_desc, index + 1)
            }
            block.addView(iv, LinearLayout.LayoutParams(MATCH, dp(200)))
            iv.setOnClickListener {
                val current = draft ?: return@setOnClickListener
                showViewer(current.photos.map { ViewerPhoto(it.photoId, it.caption) }, index) { showEditor() }
            }
            loadThumbInto(photo.photoId, iv)

            val captionRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val captionEt = PasteAwareEditText(this).apply {
                hint = getString(R.string.editor_photo_caption_hint)
                setHintTextColor(pal.textTertiary)
                setTextColor(pal.text)
                textSize = 15f
                setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
                maxLines = 3
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                background = rounded(pal.surface2, 10f, pal.border, 1f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setText(photo.caption)
                setSelection(text.length)
            }
            installScrollToTopWatchers(captionEt)
            captionEt.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    photo.caption = s?.toString() ?: ""
                }
            })
            captionRow.addView(captionEt, LinearLayout.LayoutParams(0, WRAP, 1f))

            val removeBtn = tv("✕", 18f, pal.danger, true, Gravity.CENTER).apply {
                contentDescription = getString(R.string.editor_remove_photo_desc)
                background = rippleBg(rounded(pal.surface2, 12f, pal.border, 1f), pal.ripple)
                isClickable = true
                isFocusable = true
                setOnClickListener { removeDraftPhoto(photo) }
            }
            captionRow.addView(removeBtn, LinearLayout.LayoutParams(dp(44), dp(44)).also { it.marginStart = dp(8) })
            block.addView(captionRow, lpMatch().also { it.topMargin = dp(8) })

            container.addView(block, lpMatch().also { it.bottomMargin = dp(12) })
        }
    }

    private fun removeDraftPhoto(photo: DraftPhoto) {
        val d = draft ?: return
        if (!d.photos.remove(photo)) return
        if (photo.isNew) {
            thumbCache.remove(photo.photoId)
            safeDeletePhotoAsync(photo.photoId)
        }
        renderEditorPhotos()
    }

    private fun collectEditorIntoDraft() {
        val d = draft ?: return
        // v1.5.0: 번역 보기 중인 입력칸에는 번역문이 들어 있으므로 원본(d.title/body)을 덮으지 않는다
        if (!editorShowingTranslation) {
            editorTitleEt?.let { d.title = it.text.toString() }
            editorBodyEt?.let { d.body = it.text.toString() }
        }
        editorTagsEt?.let { d.tagsText = it.text.toString() }
        editorPinSwitch?.let { d.pinned = it.isChecked }
        editorSecretSwitch?.let { d.isSecret = it.isChecked }
    }

    private fun hasEditorChanges(d: Draft): Boolean =
        signature(
            d.title, d.body, d.tagsText, d.pinned, d.isSecret, d.photos.map { it.photoId },
            d.lockSalt, d.lockHash, d.lockIterations, d.lockHint, d.lockDigits, d.icon
        ) != d.originalSignature

    private fun parseTags(text: String): List<String> =
        text.split(',', '，', '、', ' ', '\n', '\t', ';')
            .map { it.trim().trimStart('#').trim() }
            .filter { it.isNotEmpty() }
            .map { it.take(30) }
            .distinct()
            .take(30)

    private fun saveEditor() {
        val d = draft ?: return
        collectEditorIntoDraft()
        val title = d.title.trim()
        val body = d.body
        if (title.isEmpty() && body.isBlank() && d.photos.isEmpty()) {
            showToast(R.string.editor_empty_warning)
            return
        }
        // v1.4.5: 저장을 누르면 편집기·목록 모두 제목 맨 위로 되돌린다
        editorHadInsert = false
        scrollToEditorTop(smooth = false)
        val memo = MemoRecord(
            id = d.id,
            title = title,
            body = body,
            tags = parseTags(d.tagsText),
            pinned = d.pinned,
            isSecret = d.isSecret,
            createdAt = d.createdAt,
            updatedAt = System.currentTimeMillis(),
            photos = d.photos.map { PhotoRef(it.photoId, it.fileName, it.caption.trim()) },
            lockSalt = d.lockSalt,
            lockHash = d.lockHash,
            lockIterations = d.lockIterations,
            lockHint = d.lockHint,
            lockDigits = d.lockDigits,
            icon = MemoIcons.sanitize(d.icon)
        )
        val removedPhotos = d.originalPhotoIds - memo.photoIds.toSet()
        val draftId = d.id
        val isNewMemo = d.isNew
        // v1.5.6: 그룹 폴더 안에서 새로 쓴 메모면 저장과 함께 그 그룹의 memoIds 에 넣는다
        val joinPlan = if (isNewMemo) {
            pendingNewMemoGroupId?.let { gid ->
                tagGroups.firstOrNull { it.id == gid }?.let { g ->
                    QuickGroups.addMemosToGroup(listOf(memo), g, memos.toList())
                }
            }
        } else null
        val groupsAfterJoin = if (joinPlan != null) {
            tagGroups.map { if (it.id == joinPlan.group.id) joinPlan.group else it }
        } else null
        editorSaveBtn?.isEnabled = false
        worker.execute {
            try {
                vault.saveMemo(memo)
                for (pid in removedPhotos) vault.deletePhoto(pid)
                if (groupsAfterJoin != null) vault.saveTagGroups(groupsAfterJoin)
            } catch (e: Throwable) {
                main.post {
                    editorSaveBtn?.isEnabled = true
                    showAlertText(getString(R.string.editor_save_failed, e.message ?: e.javaClass.simpleName))
                }
                return@execute
            }
            main.post {
                for (pid in removedPhotos) thumbCache.remove(pid)
                val idx = memos.indexOfFirst { it.id == draftId }
                if (idx >= 0) memos[idx] = memo else memos.add(memo)
                // v1.5.0: 수정된 메모의 옛 번역 캐시는 무효 (updatedAt 이 바뀌어 새로 번역된다)
                translator.evictMemo(memo.id)
                draft = null
                pendingNewMemoGroupId = null
                if (groupsAfterJoin != null && joinPlan != null) {
                    tagGroups.clear()
                    tagGroups.addAll(groupsAfterJoin)
                    activeGroupId = joinPlan.group.id
                    activeTag = null
                }
                // v1.5.7: 새 메모를 저장하면 목록은 맨 위에서 보여 준다 (보던 메모를 그냥 닫을 때는 그 자리 유지)
                Session.listScrollY = 0
                showToast(R.string.editor_saved)
                showList()
            }
        }
    }

    private fun requestEditorBack() {
        val d = draft ?: run { showList(); return }
        collectEditorIntoDraft()
        if (!hasEditorChanges(d)) {
            discardDraft(d)
            showList()
            return
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.discard_dialog_title)
            .setMessage(R.string.discard_dialog_message)
            .setPositiveButton(R.string.discard_dialog_confirm) { _, _ ->
                discardDraft(d)
                showList()
            }
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.show()
        track(dlg)
    }

    private fun discardDraft(d: Draft) {
        for (p in d.photos) {
            if (p.isNew) {
                thumbCache.remove(p.photoId)
                safeDeletePhotoAsync(p.photoId)
            }
        }
        if (draft === d) {
            draft = null
            pendingNewMemoGroupId = null
        }
    }

    private fun confirmDeleteMemo(d: Draft) {
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.delete_dialog_title)
            .setMessage(R.string.delete_dialog_message)
            .setPositiveButton(R.string.delete_dialog_confirm) { _, _ -> deleteMemoNow(d) }
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.show()
        track(dlg)
    }

    private fun deleteMemoNow(d: Draft) {
        val photoIds = HashSet<String>()
        memos.firstOrNull { it.id == d.id }?.photoIds?.let { photoIds.addAll(it) }
        photoIds.addAll(d.originalPhotoIds)
        for (p in d.photos) if (p.isNew) photoIds.add(p.photoId)
        draft = null
        worker.execute {
            try {
                vault.deleteMemo(d.id)
                for (p in photoIds) vault.deletePhoto(p)
            } catch (_: Throwable) {
            }
            main.post {
                for (p in photoIds) thumbCache.remove(p)
                memos.removeAll { it.id == d.id }
                // v1.5.1: 지워진 메모 ID 를 사용자 지정 순서에서도 정리
                pruneMemoOrderAfterRemoval()
                // v1.5.6: 지워진 메모 ID 를 그룹 memoIds 에서도 정리
                pruneGroupMemoIdsAfterRemoval(listOf(d.id))
                translator.evictMemo(d.id)
                showToast(R.string.editor_deleted)
                showList()
            }
        }
    }

    // ---------------------------------------------------------------- photo picking

    private fun startPhotoPicker() {
        collectEditorIntoDraft()
        val pm = packageManager
        var intent = Intent(MediaStore.ACTION_PICK_IMAGES).apply {
            type = "image/*"
            val max = try {
                MediaStore.getPickImagesMaxLimit()
            } catch (_: Throwable) {
                MAX_PICK
            }
            putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, max.coerceIn(1, MAX_PICK))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        if (intent.resolveActivity(pm) == null) {
            intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        try {
            Session.skipAutoLock++
            startActivityForResult(intent, REQ_PICK_PHOTOS)
        } catch (_: Throwable) {
            if (Session.skipAutoLock > 0) Session.skipAutoLock--
            showToast(R.string.editor_pick_failed)
        }
    }

    private fun readUriBytes(uri: Uri, max: Int): ByteArray? {
        contentResolver.openInputStream(uri)?.use { input ->
            val baos = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > max) throw IllegalStateException("too large")
                baos.write(buf, 0, n)
            }
            return baos.toByteArray()
        }
        return null
    }

    private fun displayNameForPicked(uri: Uri): String {
        var name: String? = null
        try {
            contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        } catch (_: Throwable) {
        }
        val raw = (name ?: "photo").substringAfterLast('/').substringAfterLast('\\')
        val base = raw.substringBeforeLast('.', raw).ifBlank { "photo" }
            .map { ch -> if (ch.isLetterOrDigit() || ch == '-' || ch == '_') ch else '_' }
            .joinToString("").take(60).ifBlank { "photo" }
        return "$base.jpg"
    }

    private fun handlePickedPhotos(data: Intent) {
        val uris = mutableListOf<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { uris.add(it) }
            }
        } else {
            data.data?.let { uris.add(it) }
        }
        if (uris.isEmpty()) return
        val limited = uris.take(MAX_PICK)
        showToast(R.string.editor_importing_photos)
        worker.execute {
            var failed = false
            val added = mutableListOf<DraftPhoto>()
            for (uri in limited) {
                try {
                    val raw = readUriBytes(uri, 60 * 1024 * 1024) ?: throw IllegalStateException("empty")
                    val processed = PhotoProcessor.prepareForVault(raw)
                    val pid = UUID.randomUUID().toString()
                    val fileName = displayNameForPicked(uri)
                    vault.savePhoto(pid, processed)
                    added.add(DraftPhoto(pid, fileName, "", true))
                } catch (_: Throwable) {
                    failed = true
                }
            }
            main.post {
                val d = draft
                if (d == null) {
                    for (p in added) safeDeletePhotoAsync(p.photoId)
                    return@post
                }
                d.photos.addAll(added)
                if (currentScreen == SCREEN_EDITOR) renderEditorPhotos()
                if (failed) showToast(R.string.editor_pick_failed)
            }
        }
    }

    // ---------------------------------------------------------------- photo viewer

    private fun recycleViewerBitmap() {
        try {
            viewerImageView?.setBitmap(null)
        } catch (_: Throwable) {
        }
        viewerImageView = null
        try {
            viewerBitmap?.let { if (!it.isRecycled) it.recycle() }
        } catch (_: Throwable) {
        }
        viewerBitmap = null
    }

    private fun showViewer(photos: List<ViewerPhoto>, index: Int, onClose: () -> Unit) {
        if (photos.isEmpty()) return
        rememberListScroll()
        viewerPhotos = photos
        viewerIndex = index.coerceIn(0, photos.lastIndex)
        viewerOnClose = onClose
        currentScreen = SCREEN_VIEWER
        applyCapturePolicy()
        renderViewer()
    }

    private fun renderViewer() {
        screenHost.removeAllViews()
        recycleViewerBitmap()
        viewerToken++
        val token = viewerToken

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val ziv = ZoomableImageView(this)
        root.addView(ziv, FrameLayout.LayoutParams(MATCH, MATCH))
        viewerImageView = ziv

        val progress = ProgressBar(this).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        }
        root.addView(progress, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))

        val errView = tv(getString(R.string.viewer_error), 16f, Color.WHITE, false, Gravity.CENTER).apply {
            visibility = View.GONE
        }
        root.addView(errView, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER).also { it.setMargins(dp(24), 0, dp(24), 0) })

        val overlayBg = rounded(0xCC1A1A1A.toInt(), 14f, 0x55FFFFFF, 1f)
        val closeBtn = btn(getString(R.string.viewer_close), rippleBg(overlayBg, 0x33FFFFFF), Color.WHITE, 16f, 46).apply {
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { closeViewer() }
        }
        root.addView(closeBtn, FrameLayout.LayoutParams(WRAP, dp(46), Gravity.TOP or Gravity.START).also {
            it.setMargins(dp(14), dp(14), 0, 0)
        })

        val counter = tv(getString(R.string.viewer_counter, viewerIndex + 1, viewerPhotos.size), 15f, Color.WHITE, true, Gravity.CENTER).apply {
            background = rounded(0x99000000.toInt(), 12f)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        root.addView(counter, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).also {
            it.setMargins(0, dp(16), dp(14), 0)
        })

        // 사진 설명(캡션)이 있으면 화면 아래에 표시
        val caption = viewerPhotos.getOrNull(viewerIndex)?.caption?.trim().orEmpty()
        if (caption.isNotEmpty()) {
            val capView = tv(caption, 16f, Color.WHITE, false, Gravity.CENTER).apply {
                setTypeface(Typeface.DEFAULT, Typeface.NORMAL)
                background = rounded(0xB3000000.toInt(), 14f, 0x33FFFFFF, 1f)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dp(3).toFloat(), 1.15f)
            }
            val bottomMargin = if (viewerPhotos.size > 1) dp(86) else dp(24)
            root.addView(capView, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).also {
                it.setMargins(dp(16), 0, dp(16), bottomMargin)
            })
        }

        if (viewerPhotos.size > 1) {
            val nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val prev = btn(getString(R.string.viewer_prev), rippleBg(overlayBg, 0x33FFFFFF), Color.WHITE, 16f, 48).apply {
                setPadding(dp(18), 0, dp(18), 0)
                isEnabled = viewerIndex > 0
                alpha = if (viewerIndex > 0) 1f else 0.35f
                setOnClickListener {
                    if (viewerIndex > 0) {
                        viewerIndex--
                        renderViewer()
                    }
                }
            }
            nav.addView(prev, LinearLayout.LayoutParams(WRAP, dp(48)))
            val next = btn(getString(R.string.viewer_next), rippleBg(overlayBg, 0x33FFFFFF), Color.WHITE, 16f, 48).apply {
                setPadding(dp(18), 0, dp(18), 0)
                isEnabled = viewerIndex < viewerPhotos.lastIndex
                alpha = if (viewerIndex < viewerPhotos.lastIndex) 1f else 0.35f
                setOnClickListener {
                    if (viewerIndex < viewerPhotos.lastIndex) {
                        viewerIndex++
                        renderViewer()
                    }
                }
            }
            nav.addView(next, LinearLayout.LayoutParams(WRAP, dp(48)).also { it.marginStart = dp(10) })
            root.addView(nav, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START).also {
                it.setMargins(dp(14), 0, 0, dp(20))
            })
        }

        screenHost.addView(root)

        val photoId = viewerPhotos[viewerIndex].id
        worker.execute {
            val bmp = try {
                PhotoProcessor.decodeFull(vault.readPhoto(photoId))
            } catch (_: Throwable) {
                null
            }
            main.post {
                if (token != viewerToken || currentScreen != SCREEN_VIEWER) {
                    bmp?.let { if (!it.isRecycled) it.recycle() }
                    return@post
                }
                if (bmp == null) {
                    progress.visibility = View.GONE
                    errView.visibility = View.VISIBLE
                } else {
                    viewerBitmap = bmp
                    ziv.setBitmap(bmp)
                    progress.visibility = View.GONE
                }
            }
        }
    }

    private fun closeViewer() {
        viewerToken++
        recycleViewerBitmap()
        val cb = viewerOnClose
        viewerOnClose = null
        if (cb != null) cb() else showList()
        applyCapturePolicy()
    }

    // ---------------------------------------------------------------- category groups (v1.3.0)

    /** 그룹 목록을 작업 스레드에서 암호화 저장(vault/tag_groups.enc)하고 메모리 목록을 갱신 */
    private fun commitTagGroups(next: List<TagGroup>, onDone: () -> Unit) {
        worker.execute {
            try {
                vault.saveTagGroups(next)
            } catch (e: Throwable) {
                main.post {
                    showAlertText(getString(R.string.editor_save_failed, e.message ?: e.javaClass.simpleName))
                }
                return@execute
            }
            main.post {
                if (!Session.unlocked) return@post
                tagGroups.clear()
                tagGroups.addAll(next)
                onDone()
            }
        }
    }

    /** v1.3.0: 카테고리 그룹 관리 화면 (설정 → 카테고리 그룹 관리) */
    private fun showTagGroups() {
        rememberListScroll()
        currentScreen = SCREEN_TAG_GROUPS
        clearModalPinState()
        screenHost.removeAllViews()

        val root = FrameLayout(this).apply { setBackgroundColor(pal.bg) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(6))
        }
        val backBtn = iconBtn("←", getString(R.string.common_back))
        backBtn.setOnClickListener { showSettings() }
        header.addView(backBtn, square(dp(46)))
        header.addView(
            tv(getString(R.string.tag_groups_title), 22f, pal.text, true),
            LinearLayout.LayoutParams(0, WRAP, 1f).also { it.marginStart = dp(6) }
        )
        col.addView(header)

        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(110))
        }
        if (tagGroups.isEmpty()) {
            val empty = tv(getString(R.string.tag_groups_empty), 17f, pal.textSecondary, false, Gravity.CENTER).apply {
                setLineSpacing(0f, 1.3f)
            }
            list.addView(empty, lpMatch().also { it.topMargin = dp(70) })
        } else {
            for (g in tagGroups) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = rippleBg(rounded(pal.surface, 16f, pal.border, 1f), pal.ripple)
                    setPadding(dp(16), dp(14), dp(12), dp(14))
                    isClickable = true
                    isFocusable = true
                    contentDescription = getString(R.string.tag_groups_edit_desc) + " " + g.name
                    setOnClickListener { showTagGroupDialog(g) }
                }
                val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                textCol.addView(
                    tv("📁 ${g.name}", 18f, pal.text, true).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    lpMatch()
                )
                val preview = if (g.tags.isEmpty()) getString(R.string.tag_groups_tags_none)
                else g.tags.joinToString("  ") { "#$it" }
                textCol.addView(
                    tv(preview, 15f, pal.accent, true).apply { setLineSpacing(0f, 1.15f) },
                    lpMatch().also { it.topMargin = dp(4) }
                )
                card.addView(textCol, LinearLayout.LayoutParams(0, WRAP, 1f))
                card.addView(tv("›", 22f, pal.textTertiary))
                list.addView(card, lpMatch().also { it.bottomMargin = dp(10) })
            }
        }
        scroll.addView(list, ViewGroup.LayoutParams(MATCH, WRAP))
        col.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        // 왼손잡이 배려: '+ 새 그룹' 은 왼쪽 아래 — v1.4.1: 제목 입력창 없이 메모 목록의 빠른 선택 모드로 바로 들어간다
        val newBtn = btn(
            getString(R.string.tag_groups_new),
            rippleBg(rounded(pal.accent, 18f), rippleOnAccent()),
            pal.onAccent, 18f, 56
        ).apply {
            elevation = dp(6).toFloat()
            setPadding(dp(24), 0, dp(24), 0)
            setOnClickListener {
                showList()
                beginQuickGroupPick()
            }
        }
        root.addView(newBtn, FrameLayout.LayoutParams(WRAP, dp(56), Gravity.BOTTOM or Gravity.START).also {
            it.setMargins(dp(18), 0, 0, dp(22))
        })

        screenHost.addView(root)
    }

    /** v1.4.1: 이미 만든 그룹의 편집·이름 변경·삭제 전용 대화상자 (새 그룹은 '+ 그룹' → 빠른 선택 → 합친 뒤 제목 입력) */
    private fun showTagGroupDialog(group: TagGroup) {
        // 체크박스에 보여 줄 카테고리: 보이는 메모의 태그 + 이 그룹에 이미 들어 있던 태그
        // (잠긴 메모의 태그는 빠른 확인 10분 중일 때만 보인다)
        val ordered = LinkedHashMap<String, String>() // 소문자 키 → 화면에 보여 줄 표기
        for (t in TagGroups.visibleTags(memos, isQuickUnlocked())) {
            val n = TagGroups.normalizeTag(t)
            if (n.isNotEmpty()) ordered.putIfAbsent(n.lowercase(Locale.ROOT), n)
        }
        group.tags.forEach { raw ->
            val n = TagGroups.normalizeTag(raw)
            if (n.isNotEmpty()) ordered.putIfAbsent(n.lowercase(Locale.ROOT), n)
        }
        val checkedKeys = LinkedHashSet<String>()
        group.tags.forEach { raw ->
            val n = TagGroups.normalizeTag(raw)
            if (n.isNotEmpty()) checkedKeys.add(n.lowercase(Locale.ROOT))
        }
        // v1.5.6: 메모 ID 기반 그룹은 태그가 아니라 고른 메모를 직접 담는 폴더 → 이름 변경·삭제만 보여 준다
        val isMemoFolder = group.memoIds.isNotEmpty()

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(8))
        }
        val nameEt = EditText(this).apply {
            hint = getString(R.string.tag_group_name_hint)
            setHintTextColor(pal.textTertiary)
            setTextColor(pal.text)
            textSize = 17f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            background = rounded(pal.surface2, 12f, pal.border, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setText(group.name)
            setSelection(text.length)
        }
        col.addView(nameEt, lpMatch())

        if (!isMemoFolder) {
            col.addView(
                tv(getString(R.string.tag_group_tags_label), 14f, pal.textSecondary, true)
                    .also { it.setPadding(dp(2), dp(14), dp(2), dp(4)) },
                lpMatch()
            )
        } else {
            col.addView(
                tv(getString(R.string.tag_group_memo_folder_note), 14f, pal.textSecondary)
                    .also {
                        it.setPadding(dp(2), dp(14), dp(2), dp(4))
                        it.setLineSpacing(0f, 1.2f)
                    },
                lpMatch()
            )
        }

        val checksHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val checks = HashMap<String, CheckBox>()
        val emptyHint = tv(getString(R.string.tag_group_tags_empty), 14f, pal.textTertiary).apply {
            setLineSpacing(0f, 1.2f)
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        checksHost.addView(emptyHint, lpMatch())

        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val tint = ColorStateList(states, intArrayOf(pal.accent, pal.textTertiary))

        fun addCheck(key: String, label: String, checked: Boolean) {
            val cb = CheckBox(this).apply {
                text = "#$label"
                textSize = 17f
                setTextColor(pal.text)
                buttonTintList = tint
                isChecked = checked
                minHeight = dp(48)
                setPadding(dp(6), dp(4), dp(6), dp(4))
                setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) checkedKeys.add(key) else checkedKeys.remove(key)
                }
            }
            checks[key] = cb
            checksHost.addView(cb, lpMatch())
        }
        for ((key, label) in ordered) addCheck(key, label, key in checkedKeys)

        fun refreshEmptyHint() {
            emptyHint.visibility = if (checks.isEmpty()) View.VISIBLE else View.GONE
        }
        refreshEmptyHint()
        if (!isMemoFolder) col.addView(checksHost, lpMatch())

        // 새 카테고리 추가 — 그룹을 만들면서 바로 새 카테고리 이름을 넣을 수 있다 (예: A목록, C목록)
        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val newTagEt = EditText(this).apply {
            hint = getString(R.string.tag_group_new_tag_hint)
            setHintTextColor(pal.textTertiary)
            setTextColor(pal.text)
            textSize = 16f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            background = rounded(pal.surface2, 12f, pal.border, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        addRow.addView(newTagEt, LinearLayout.LayoutParams(0, WRAP, 1f))
        val addBtn = btn(
            getString(R.string.tag_group_add_tag_btn),
            rippleBg(rounded(pal.accent, 12f), rippleOnAccent()),
            pal.onAccent, 15f, 46
        ).apply {
            setPadding(dp(18), 0, dp(18), 0)
            setOnClickListener {
                val n = TagGroups.normalizeTag(newTagEt.text.toString())
                if (n.isEmpty()) return@setOnClickListener
                val key = n.lowercase(Locale.ROOT)
                val cb = checks[key]
                if (cb != null) {
                    cb.isChecked = true
                } else {
                    ordered[key] = n
                    addCheck(key, n, true)
                    refreshEmptyHint()
                }
                newTagEt.setText("")
            }
        }
        addRow.addView(addBtn, lpWrap().also { it.marginStart = dp(8) })
        if (!isMemoFolder) col.addView(addRow, lpMatch().also { it.topMargin = dp(14) })

        val scroll = ScrollView(this).apply {
            addView(col, ViewGroup.LayoutParams(MATCH, WRAP))
        }

        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.tag_group_dialog_edit_title)
            .setView(scroll)
            .setPositiveButton(R.string.action_save, null)
            .setNegativeButton(R.string.common_cancel, null)
            .setNeutralButton(R.string.tag_group_delete_btn, null)
        val dlg = builder.create()
        val afterChange: () -> Unit = {
            when (currentScreen) {
                SCREEN_LIST -> refreshList()
                SCREEN_TAG_GROUPS -> showTagGroups()
            }
        }
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = TagGroups.normalizeName(nameEt.text.toString())
                if (name.isEmpty()) {
                    nameEt.error = getString(R.string.tag_group_name_required)
                    nameEt.requestFocus()
                    return@setOnClickListener
                }
                // 체크한 카테고리 (화면에 보여 준 순서대로) — 메모 ID 기반 그룹은 태그를 그대로 두고 이름만 바꾼다
                val selected = if (isMemoFolder) group.tags else ordered.entries.filter { checkedKeys.contains(it.key) }.map { it.value }
                if (selected.isEmpty() && !isMemoFolder) {
                    showToast(R.string.tag_group_need_tags)
                    return@setOnClickListener
                }
                val updated = TagGroups.withChanges(group, name, selected)
                val next = tagGroups.toMutableList()
                val idx = next.indexOfFirst { it.id == updated.id }
                if (idx >= 0) next[idx] = updated
                try {
                    dlg.dismiss()
                } catch (_: Throwable) {
                }
                commitTagGroups(next) {
                    showToast(R.string.tag_group_saved)
                    afterChange()
                }
            }
            val delBtn = dlg.getButton(AlertDialog.BUTTON_NEUTRAL)
            delBtn.setTextColor(pal.danger)
            delBtn.setOnClickListener { confirmDeleteTagGroup(group, dlg, afterChange) }
        }
        dlg.setOnDismissListener { shownDialogs.remove(dlg) }
        dlg.show()
        shownDialogs.add(dlg)
    }

    /** v1.3.0: 그룹 삭제 확인 — 그룹만 지우고 메모·태그는 그대로 라고 분명히 알린다 */
    private fun confirmDeleteTagGroup(group: TagGroup, parent: AlertDialog, afterChange: () -> Unit) {
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.tag_group_delete_confirm_title)
            .setMessage(getString(R.string.tag_group_delete_confirm_msg, group.name))
            .setPositiveButton(R.string.tag_group_delete_btn) { _, _ ->
                val next = TagGroups.without(tagGroups.toList(), group.id)
                try {
                    parent.dismiss()
                } catch (_: Throwable) {
                }
                commitTagGroups(next) {
                    if (activeGroupId == group.id) activeGroupId = null
                    showToast(R.string.tag_group_deleted)
                    afterChange()
                }
            }
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.show()
        track(dlg)
    }

    // ---------------------------------------------------------------- settings

    private fun sectionHeader(text: String): TextView =
        tv(text, 14f, pal.accent, true).apply { setPadding(dp(4), dp(18), dp(4), dp(8)) }

    private fun noteText(text: String): TextView =
        tv(text, 13f, pal.textTertiary).apply {
            setLineSpacing(0f, 1.25f)
            setPadding(dp(4), dp(6), dp(4), dp(2))
        }

    private fun rowButton(label: String, value: String? = null, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rippleBg(rounded(pal.surface, 14f, pal.border, 1f), pal.ripple)
            setPadding(dp(16), dp(16), dp(14), dp(16))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        row.addView(tv(label, 17f, pal.text, true), LinearLayout.LayoutParams(0, WRAP, 1f).also { it.marginEnd = dp(8) })
        if (value != null) {
            row.addView(tv(value, 15f, pal.accent, true).also { it.setPadding(dp(4), 0, dp(8), 0) })
        }
        row.addView(tv("›", 22f, pal.textTertiary))
        return row
    }

    private fun pill(label: String, active: Boolean, onClick: () -> Unit): TextView =
        tv(label, 14f, if (active) pal.onAccent else pal.text, true, Gravity.CENTER).apply {
            background = rippleBg(
                rounded(if (active) pal.accent else pal.surface2, 14f, if (active) null else pal.border, 1f),
                pal.ripple
            )
            setPadding(dp(14), dp(10), dp(14), dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun showSettings() {
        rememberListScroll()
        currentScreen = SCREEN_SETTINGS
        listTranslationStatus = null
        settingsTranslationStatus = null
        editorBannerRow = null; editorBannerLabel = null; editorTogglePill = null
        clearSelectionState()
        dismissSnackbar()
        clearModalPinState()
        screenHost.removeAllViews()

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(pal.bg) }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(6))
        }
        val backBtn = iconBtn("←", getString(R.string.settings_back))
        backBtn.setOnClickListener { showList() }
        header.addView(backBtn, square(dp(46)))
        header.addView(
            tv(getString(R.string.settings_title), 22f, pal.text, true),
            LinearLayout.LayoutParams(0, WRAP, 1f).also { it.marginStart = dp(6) }
        )
        root.addView(header)

        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(28))
        }

        // v1.4.2: 설정 맨 위에 현재 버전을 크게 표시 — 구버전 APK를 쓰고 있지 않은지 바로 확인
        col.addView(
            tv(
                getString(
                    R.string.settings_version_badge,
                    AppUpdateManager.currentVersionName(this),
                    AppUpdateManager.currentVersionCode(this)
                ),
                15f, pal.accent, true
            ).also { it.setPadding(dp(6), dp(6), dp(4), 0) }
        )

        // ---- 보안
        col.addView(sectionHeader(getString(R.string.settings_section_security)))
        val hasPin = PinHasher.decode(prefs.pinHash) != null
        col.addView(
            rowButton(
                getString(if (hasPin) R.string.settings_change_pin else R.string.settings_master_pin_create),
                if (hasPin) null else getString(R.string.settings_master_pin_none)
            ) {
                if (hasPin) showChangePinCurrent() else showCreateMasterPinFlow(restore = { showSettings() })
            }
        )

        // v1.1.0: 앱 시작 시 전체 잠금 (기본 꺼짐 — 일반 메모는 바로 열림)
        val appLockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(pal.surface, 14f, pal.border, 1f)
            setPadding(dp(16), dp(8), dp(12), dp(8))
        }
        val appLockCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appLockCol.addView(tv(getString(R.string.settings_app_lock), 16f, pal.text, true), lpMatch())
        appLockCol.addView(
            tv(getString(R.string.settings_app_lock_desc), 13f, pal.textTertiary).apply { setLineSpacing(0f, 1.15f) },
            lpMatch().also { it.topMargin = dp(2) }
        )
        appLockRow.addView(appLockCol, LinearLayout.LayoutParams(0, WRAP, 1f))
        val appLockSwitch = Switch(this).apply { isChecked = prefs.appLockEnabled }
        appLockSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                if (PinHasher.decode(prefs.pinHash) == null) {
                    // PIN 이 없으면 먼저 만들어야 전체 잠금을 켤 수 있다
                    showCreateMasterPinFlow(restore = { showSettings() }) { ok ->
                        if (ok) {
                            prefs.appLockEnabled = true
                            showToast(R.string.settings_app_lock_on_toast)
                        }
                        if (currentScreen == SCREEN_SETTINGS) showSettings()
                    }
                } else {
                    prefs.appLockEnabled = true
                    showToast(R.string.settings_app_lock_on_toast)
                }
            } else {
                prefs.appLockEnabled = false
                showToast(R.string.settings_app_lock_off_toast)
            }
        }
        appLockRow.addView(appLockSwitch)
        col.addView(appLockRow, lpMatch().also { it.topMargin = dp(8) })

        val bioAvailable = BiometricHelper.canAuthenticate(this)
        val bioRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(pal.surface, 14f, pal.border, 1f)
            setPadding(dp(16), dp(8), dp(12), dp(8))
        }
        val bioLabel = tv(
            if (bioAvailable) getString(R.string.settings_biometric) else getString(R.string.settings_biometric_unavailable),
            16f, if (bioAvailable) pal.text else pal.textTertiary
        ).apply { setLineSpacing(0f, 1.1f) }
        bioRow.addView(bioLabel, LinearLayout.LayoutParams(0, WRAP, 1f))
        val bioSwitch = Switch(this).apply {
            isChecked = prefs.biometricEnabled && bioAvailable
            isEnabled = bioAvailable
        }
        bioSwitch.setOnCheckedChangeListener { _, checked ->
            if (!bioAvailable) return@setOnCheckedChangeListener
            if (checked) {
                launchBiometric(
                    title = getString(R.string.settings_biometric_confirm_title),
                    subtitle = getString(R.string.settings_biometric_confirm_subtitle),
                    onSuccess = {
                        prefs.biometricEnabled = true
                        showToast(R.string.settings_biometric_enabled)
                    },
                    onFailure = {
                        bioSwitch.isChecked = false
                    }
                )
            } else {
                prefs.biometricEnabled = false
                showToast(R.string.settings_biometric_disabled)
            }
        }
        bioRow.addView(bioSwitch)
        col.addView(bioRow, lpMatch().also { it.topMargin = dp(8) })

        // v1.1.0: 잠긴 메모를 열 때 지문 자동 확인 (생체 인증이 가능한 기기에서만)
        if (bioAvailable) {
            val autoBioRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(pal.surface, 14f, pal.border, 1f)
                setPadding(dp(16), dp(8), dp(12), dp(8))
            }
            autoBioRow.addView(
                tv(getString(R.string.settings_auto_biometric), 16f, pal.text).apply { setLineSpacing(0f, 1.1f) },
                LinearLayout.LayoutParams(0, WRAP, 1f)
            )
            val autoBioSwitch = Switch(this).apply { isChecked = prefs.autoBiometricLockedMemo }
            autoBioSwitch.setOnCheckedChangeListener { _, checked ->
                prefs.autoBiometricLockedMemo = checked
            }
            autoBioRow.addView(autoBioSwitch)
            col.addView(autoBioRow, lpMatch().also { it.topMargin = dp(8) })
        }

        // v1.4.2: 스크린샷 허용 (기본 켜짐) — 일반 목록·메모·설정 화면은 허용, PIN 키패드·잠김/비밀 메모는 계속 보호
        val shotRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(pal.surface, 14f, pal.border, 1f)
            setPadding(dp(16), dp(8), dp(12), dp(8))
        }
        val shotCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        shotCol.addView(tv(getString(R.string.settings_allow_screenshots), 16f, pal.text, true), lpMatch())
        shotCol.addView(
            tv(getString(R.string.settings_allow_screenshots_desc), 13f, pal.textTertiary).apply { setLineSpacing(0f, 1.15f) },
            lpMatch().also { it.topMargin = dp(2) }
        )
        shotRow.addView(shotCol, LinearLayout.LayoutParams(0, WRAP, 1f))
        val shotSwitch = Switch(this).apply { isChecked = prefs.allowScreenshots }
        shotSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.allowScreenshots = checked
            // 앱을 다시 시작하지 않아도 지금 화면부터 바로 적용된다
            applyCapturePolicy()
            showToast(if (checked) R.string.settings_allow_screenshots_on_toast else R.string.settings_allow_screenshots_off_toast)
        }
        shotRow.addView(shotSwitch)
        col.addView(shotRow, lpMatch().also { it.topMargin = dp(8) })

        // ---- 화면
        col.addView(sectionHeader(getString(R.string.settings_section_display)))
        // v1.5.6: 목록 순서 잠금 — 기본 켜짐. 목록 화면 '빠른 확인' 옆 알약과 같은 설정을 미러링한다
        val dragLockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(pal.surface, 14f, pal.border, 1f)
            setPadding(dp(16), dp(8), dp(12), dp(8))
        }
        val dragLockCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dragLockCol.addView(tv(getString(R.string.settings_drag_lock), 16f, pal.text, true), lpMatch())
        dragLockCol.addView(
            tv(getString(R.string.settings_drag_lock_desc), 13f, pal.textTertiary).apply { setLineSpacing(0f, 1.15f) },
            lpMatch().also { it.topMargin = dp(2) }
        )
        dragLockRow.addView(dragLockCol, LinearLayout.LayoutParams(0, WRAP, 1f))
        val dragLockSwitch = Switch(this).apply { isChecked = prefs.dragReorderLocked }
        dragLockSwitch.setOnCheckedChangeListener { _, checked ->
            if (prefs.dragReorderLocked == checked) return@setOnCheckedChangeListener
            prefs.dragReorderLocked = checked
            showToast(if (checked) R.string.settings_drag_lock_on_toast else R.string.settings_drag_lock_off_toast)
        }
        dragLockRow.addView(dragLockSwitch)
        col.addView(dragLockRow, lpMatch().also { it.topMargin = dp(8) })
        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(pal.surface, 14f, pal.border, 1f)
            setPadding(dp(16), dp(10), dp(12), dp(10))
        }
        themeRow.addView(tv(getString(R.string.settings_theme), 17f, pal.text), LinearLayout.LayoutParams(0, WRAP, 1f))
        val darkBtn = pill(getString(R.string.theme_dark), prefs.darkTheme) {
            if (!prefs.darkTheme) {
                prefs.darkTheme = true
                recreateKeepingUnlocked()
            }
        }
        themeRow.addView(darkBtn, lpWrap())
        val lightBtn = pill(getString(R.string.theme_light), !prefs.darkTheme) {
            if (prefs.darkTheme) {
                prefs.darkTheme = false
                recreateKeepingUnlocked()
            }
        }
        themeRow.addView(lightBtn, lpWrap().also { it.marginStart = dp(8) })
        col.addView(themeRow, lpMatch().also { it.topMargin = dp(8) })

        col.addView(
            rowButton(getString(R.string.settings_language), LocaleHelper.displayName(this, prefs.appLanguage)) {
                showLanguageDialog()
            },
            lpMatch().also { it.topMargin = dp(8) }
        )

        // v1.5.0: 온디바이스 번역 토글 — 기본 켜짐, 잠긴 메모 제외·원본 보존을 안내
        val translateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(pal.surface, 14f, pal.border, 1f)
            setPadding(dp(16), dp(8), dp(12), dp(8))
        }
        val translateCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        translateCol.addView(tv(getString(R.string.settings_auto_translate), 16f, pal.text, true), lpMatch())
        translateCol.addView(
            tv(getString(R.string.settings_auto_translate_desc), 13f, pal.textTertiary).apply { setLineSpacing(0f, 1.15f) },
            lpMatch().also { it.topMargin = dp(2) }
        )
        translateRow.addView(translateCol, LinearLayout.LayoutParams(0, WRAP, 1f))
        val translateSwitch = Switch(this).apply { isChecked = prefs.autoTranslate }
        translateSwitch.setOnCheckedChangeListener { _, checked ->
            if (prefs.autoTranslate == checked) return@setOnCheckedChangeListener
            prefs.autoTranslate = checked
            if (checked) {
                warmUpTranslations()
                showToast(R.string.settings_auto_translate_on_toast)
            } else {
                translator.clearCache()
                showToast(R.string.settings_auto_translate_off_toast)
                renderTranslationStatus()
            }
        }
        translateRow.addView(translateSwitch)
        col.addView(translateRow, lpMatch().also { it.topMargin = dp(8) })
        col.addView(noteText(getString(R.string.settings_auto_translate_note)))
        val settingsTransStatus = tv("", 13f, pal.accent, true).apply {
            setPadding(dp(4), dp(4), dp(4), dp(2))
            setLineSpacing(0f, 1.15f)
            visibility = View.GONE
            isClickable = true
            isFocusable = true
        }
        col.addView(settingsTransStatus, lpMatch())
        settingsTranslationStatus = settingsTransStatus

        // ---- 카테고리 그룹 (v1.3.0)
        col.addView(sectionHeader(getString(R.string.settings_section_groups)))
        col.addView(
            rowButton(
                getString(R.string.settings_tag_groups),
                getString(R.string.settings_tag_groups_count, tagGroups.size)
            ) { showTagGroups() },
            lpMatch().also { it.topMargin = dp(8) }
        )

        // ---- 암호화 백업 (Google 드라이브 / BeeFiles)
        col.addView(sectionHeader(getString(R.string.settings_section_backup)))
        col.addView(rowButton(getString(R.string.settings_backup_export)) { exportBackupFlow(shareInstead = false) })
        col.addView(
            rowButton(getString(R.string.settings_backup_import)) { importBackupFlow() },
            lpMatch().also { it.topMargin = dp(8) }
        )
        col.addView(
            rowButton(getString(R.string.settings_backup_share)) { exportBackupFlow(shareInstead = true) },
            lpMatch().also { it.topMargin = dp(8) }
        )
        // v1.5.5: 이미 2개씩 생긴 중복 메모를 같은 내용 기준으로 찾아 원본 1개만 남긴다 (확인 후에만 삭제)
        col.addView(
            rowButton(getString(R.string.settings_dedup_memos)) { runDuplicateCleanupFlow() },
            lpMatch().also { it.topMargin = dp(8) }
        )
        col.addView(noteText(getString(R.string.settings_backup_hint)))
        col.addView(noteText(getString(R.string.settings_backup_note)))

        // ---- 업데이트
        col.addView(sectionHeader(getString(R.string.settings_section_update)))
        col.addView(
            tv(getString(R.string.settings_current_version, AppUpdateManager.currentVersionName(this)), 15f, pal.textSecondary)
                .also { it.setPadding(dp(4), dp(2), dp(4), dp(6)) }
        )
        col.addView(rowButton(getString(R.string.settings_check_update)) { checkForUpdate() })
        col.addView(noteText(getString(R.string.settings_update_note)))

        // ---- 앱 정보
        col.addView(sectionHeader(getString(R.string.settings_section_about)))
        col.addView(
            tv(
                getString(
                    R.string.settings_about_version,
                    AppUpdateManager.currentVersionName(this),
                    AppUpdateManager.currentVersionCode(this)
                ),
                16f, pal.text, true
            ).also { it.setPadding(dp(4), dp(4), dp(4), dp(6)) }
        )
        col.addView(noteText(getString(R.string.settings_about_privacy)))
        col.addView(noteText(getString(R.string.settings_about_encryption)))
        col.addView(noteText(getString(R.string.settings_about_secure)))

        scroll.addView(col)
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        screenHost.addView(root)
        renderTranslationStatus()
    }

    private fun recreateKeepingUnlocked() {
        Session.pendingScreen = SCREEN_SETTINGS
        Session.skipAutoLock++
        recreate()
    }

    private fun showLanguageDialog() {
        val labels = arrayOf(
            getString(R.string.lang_system),
            getString(R.string.lang_ko),
            getString(R.string.lang_en),
            getString(R.string.lang_ja)
        )
        val tags = arrayOf("system", "ko", "en", "ja")
        val current = tags.indexOf(prefs.appLanguage).coerceAtLeast(0)
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.settings_language)
            .setSingleChoiceItems(labels, current) { d, which ->
                d.dismiss()
                val tag = tags[which]
                if (tag != prefs.appLanguage) applyLanguage(tag)
            }
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.show()
        track(dlg)
    }

    private fun applyLanguage(lang: String) {
        prefs.appLanguage = lang
        try {
            val lm = getSystemService(LocaleManager::class.java)
            lm.applicationLocales = if (lang == "system") LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(lang)
        } catch (_: Throwable) {
        }
        Session.pendingScreen = SCREEN_SETTINGS
        Session.skipAutoLock++
        // v1.5.0: 언어를 바꾸면 잠기지 않은 메모를 새 언어로 온디바이스 번역한다
        Session.justSwitchedLanguage = true
        recreate()
    }

    private fun resolvedLanguage(): String {
        val pref = prefs.appLanguage
        if (pref == "ko" || pref == "en" || pref == "ja") return pref
        val loc = try {
            resources.configuration.locales[0]?.language ?: "en"
        } catch (_: Throwable) {
            "en"
        }
        return if (loc == "ko" || loc == "ja" || loc == "en") loc else "en"
    }

    // ---------------------------------------------------------------- backup: export / share / import

    /** v1.5.4: 메모리에 들고 있는 백업 비밀번호를 0으로 채워 지운다 */
    private fun clearPendingBackupPassword() {
        Session.pendingBackupPassword?.fill('\u0000')
        Session.pendingBackupPassword = null
    }

    /** v1.5.4: 가져온 백업 파일 바이트를 0으로 채워 지운다 */
    private fun clearPendingImportBytes() {
        Session.pendingImportBytes?.fill(0)
        Session.pendingImportBytes = null
    }

    /** v1.5.4: 빈 백업을 쓰지 않을 때, 파일 선택 창(ACTION_CREATE_DOCUMENT)이 미리 만들어 둔 빈 파일을 지운다 */
    private fun deleteCreatedDocumentQuietly(uri: Uri) {
        try {
            DocumentsContract.deleteDocument(contentResolver, uri)
        } catch (_: Throwable) {
            try {
                contentResolver.delete(uri, null, null)
            } catch (_: Throwable) {
            }
        }
    }

    private fun backupPasswordEdit(hintText: String): EditText =
        EditText(this).apply {
            hint = hintText
            setHintTextColor(pal.textTertiary)
            setTextColor(pal.text)
            textSize = 17f
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            background = rounded(pal.surface2, 12f, pal.border, 1f)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

    private fun exportBackupFlow(shareInstead: Boolean) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), dp(4)) }
        val pw = backupPasswordEdit(getString(R.string.backup_password_hint))
        val pw2 = backupPasswordEdit(getString(R.string.backup_password_confirm_hint))
        col.addView(pw, lpMatch())
        col.addView(pw2, lpMatch().also { it.topMargin = dp(10) })
        val positiveLabel = getString(if (shareInstead) R.string.backup_share_action else R.string.backup_action_export)
        val dlg = AlertDialog.Builder(this)
            .setTitle(if (shareInstead) R.string.backup_share_dialog_title else R.string.backup_export_dialog_title)
            .setMessage(R.string.backup_export_dialog_message)
            .setView(col)
            .setPositiveButton(positiveLabel, null)
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val p1 = pw.text.toString()
                val p2 = pw2.text.toString()
                when {
                    p1.length < 8 -> {
                        pw.error = getString(R.string.backup_password_short)
                        pw.requestFocus()
                    }
                    p1 != p2 -> {
                        pw2.error = getString(R.string.backup_password_mismatch)
                        pw2.requestFocus()
                    }
                    else -> {
                        dlg.dismiss()
                        Session.pendingBackupPassword = p1.toCharArray()
                        if (shareInstead) launchShareBackup() else launchCreateBackupDocument()
                    }
                }
            }
        }
        dlg.setOnDismissListener { shownDialogs.remove(dlg) }
        dlg.show()
        protectPasswordDialog(dlg)
        shownDialogs.add(dlg)
    }

    private fun newBackupFileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        return getString(R.string.backup_file_name, stamp)
    }

    private fun launchCreateBackupDocument() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, newBackupFileName())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        try {
            Session.skipAutoLock++
            Session.exportPickerOpen = true
            startActivityForResult(intent, REQ_EXPORT_BACKUP)
        } catch (_: Throwable) {
            Session.exportPickerOpen = false
            if (Session.skipAutoLock > 0) Session.skipAutoLock--
            clearPendingBackupPassword()
            showAlertText(getString(R.string.backup_export_failed, "no document picker"))
        }
    }

    /** 같은 암호화 백업을 cacheDir/backup 에 만들어 시스템 공유 창(ACTION_SEND)으로 보낸다 (BeeFiles 등) */
    private fun launchShareBackup() {
        val password = Session.pendingBackupPassword
        Session.pendingBackupPassword = null
        if (password == null || password.isEmpty()) return
        val name = newBackupFileName()
        showProgressDialog(getString(R.string.backup_export_progress_title), getString(R.string.backup_export_progress_message))
        worker.execute {
            try {
                // v1.5.4: 메모리 목록 대신 암호화 금고(vault)에서 직접 읽는다 — 잠금으로 화면 목록이 비어도
                // 금고의 메모·그룹을 빠짐없이 백업한다 (사용자의 백업 비밀번호로만 열 수 있음)
                val snapshot = vault.loadMemos()
                val groupsSnapshot = vault.loadTagGroups()
                val orderSnapshot = vault.loadMemoOrder()
                val built = buildEncryptedBackup(snapshot, groupsSnapshot, orderSnapshot, password)
                if (!BackupExportPolicy.shouldWrite(built.memoCount, built.photoCount, built.groupCount)) {
                    main.post {
                        dismissProgressDialog()
                        showAlertText(getString(R.string.backup_export_empty_title), getString(R.string.backup_export_empty_message))
                    }
                    return@execute
                }
                val dir = File(cacheDir, "backup").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val file = File(dir, name)
                file.outputStream().use { out ->
                    out.write(built.blob)
                    out.flush()
                }
                main.post {
                    dismissProgressDialog()
                    if (!Session.unlocked) {
                        // v1.5.4: 공유 파일을 만드는 사이 앱이 잠겼으면 파일을 지우고 안내 창을 띄운다 (조용히 끝내지 않음)
                        file.delete()
                        showAlertText(getString(R.string.backup_share_locked_title), getString(R.string.backup_share_locked_message))
                        return@post
                    }
                    shareBackupFile(file)
                }
            } catch (e: Throwable) {
                main.post {
                    dismissProgressDialog()
                    showAlertText(getString(R.string.backup_share_failed, e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    private fun shareBackupFile(file: File) {
        try {
            val uri = Uri.parse("content://${packageName}.fileprovider/backup/${file.name}")
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                putExtra(Intent.EXTRA_TITLE, file.name)
                clipData = ClipData.newUri(contentResolver, file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(send, getString(R.string.backup_share_dialog_title)).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Session.skipAutoLock++
            startActivity(chooser)
            showToast(R.string.backup_share_chooser_hint)
        } catch (_: Throwable) {
            if (Session.skipAutoLock > 0) Session.skipAutoLock--
            showAlertText(getString(R.string.backup_share_no_app))
        }
    }

    /** v1.5.4: 실제로 아카이브에 담긴 암호문과 개수 (메모리 목록 미리보기가 아니라 결과 기준) */
    private class EncryptedBackup(
        val blob: ByteArray,
        val memoCount: Int,
        val photoCount: Int,
        val groupCount: Int
    )

    /** 메모(암호화된 사진 + 설명 포함) · 카테고리 그룹(v1.3.0+) · 사용자 지정 메모 순서(v1.5.5)를 평문 아카이브로 모아 백업 비밀번호로 AES-256-GCM 암호화 */
    private fun buildEncryptedBackup(
        snapshot: List<MemoRecord>,
        groupsSnapshot: List<TagGroup>,
        orderSnapshot: List<String>,
        password: CharArray
    ): EncryptedBackup {
        try {
            val photos = ArrayList<ArchivePhoto>()
            val memosOut = ArrayList<MemoRecord>()
            for (m in snapshot) {
                val kept = ArrayList<PhotoRef>()
                for (ref in m.photos) {
                    try {
                        val bytes = vault.readPhoto(ref.id)
                        photos.add(ArchivePhoto(ref.id, ref.fileName, ref.caption, bytes))
                        kept.add(ref)
                    } catch (_: Throwable) {
                        // 읽지 못한 사진은 목록에서 제외
                    }
                }
                memosOut.add(if (kept.size == m.photos.size) m else m.copy(photos = kept))
            }
            // v1.5.5: 사용자가 끌어서 정한 메모 순서도 그대로 백업에 담는다 (SMEMOAR6)
            val archive = ArchiveData(memosOut, photos, groupsSnapshot, orderSnapshot)
            // v1.5.4: 메모·사진·그룹이 모두 0개인 빈 아카이브는 암호화하지 않고 빈 결과를 돌려준다
            // (호출한 쪽에서 BackupExportPolicy 로 확인해 파일을 쓰지 않고 안내 창을 띄운다)
            val blob = if (BackupExportPolicy.shouldWrite(archive)) {
                BackupCrypto.encrypt(ArchiveCodec.encodeArchive(archive), password, BackupCrypto.DEFAULT_ITERATIONS)
            } else {
                ByteArray(0)
            }
            return EncryptedBackup(blob, archive.memos.size, archive.photos.size, archive.tagGroups.size)
        } finally {
            password.fill('\u0000')
        }
    }

    private fun runExport(uri: Uri) {
        val password = Session.pendingBackupPassword
        Session.pendingBackupPassword = null
        if (password == null || password.isEmpty()) {
            // v1.5.4: 파일 선택 창이 미리 만들어 둔 빈 파일을 남기지 않고 다시 시도하라고 알린다
            deleteCreatedDocumentQuietly(uri)
            showAlertText(getString(R.string.backup_export_expired_title), getString(R.string.backup_export_expired_message))
            return
        }
        showProgressDialog(getString(R.string.backup_export_progress_title), getString(R.string.backup_export_progress_message))
        worker.execute {
            try {
                // v1.5.4: 메모리 목록(memos·tagGroups)은 파일 선택 창을 고르는 사이 자동 잠금으로 비워질 수 있다.
                // 화면 상태와 상관없이 암호화 금고(vault)에서 직접 읽어 사용자의 백업 비밀번호로 다시 암호화한다.
                val snapshot = vault.loadMemos()
                val groupsSnapshot = vault.loadTagGroups()
                val orderSnapshot = vault.loadMemoOrder()
                val built = buildEncryptedBackup(snapshot, groupsSnapshot, orderSnapshot, password)
                if (!BackupExportPolicy.shouldWrite(built.memoCount, built.photoCount, built.groupCount)) {
                    // 빈 .safememo 를 조용히 쓰지 않는다 — 선택 창이 만들어 둔 빈 파일을 지우고 안내 창을 띄운다
                    deleteCreatedDocumentQuietly(uri)
                    main.post {
                        dismissProgressDialog()
                        showAlertText(getString(R.string.backup_export_empty_title), getString(R.string.backup_export_empty_message))
                    }
                    return@execute
                }
                val out = contentResolver.openOutputStream(uri, "wt")
                    ?: throw IllegalStateException("cannot open output")
                out.use {
                    it.write(built.blob)
                    it.flush()
                }
                main.post {
                    dismissProgressDialog()
                    // 잠금 화면으로 돌아갔더라도 메모 내용은 보여 주지 않고 저장 결과만 알린다 (showList() 호출 없음)
                    showToast(getString(R.string.backup_export_success, built.memoCount, built.photoCount))
                }
            } catch (e: Throwable) {
                main.post {
                    dismissProgressDialog()
                    showAlertText(getString(R.string.backup_export_failed, e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    private fun importBackupFlow() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            Session.skipAutoLock++
            Session.importPickerOpen = true
            startActivityForResult(intent, REQ_IMPORT_BACKUP)
        } catch (_: Throwable) {
            Session.importPickerOpen = false
            if (Session.skipAutoLock > 0) Session.skipAutoLock--
            showAlertText(getString(R.string.backup_import_failed, "no document picker"))
        }
    }

    private fun readImportFile(uri: Uri) {
        worker.execute {
            try {
                val bytes = readUriBytes(uri, 200 * 1024 * 1024) ?: throw IllegalStateException("empty file")
                main.post {
                    // v1.5.4: 파일을 고르는 사이 앱이 잠겼으면 잠금 화면 위에 비밀번호 창을 띄우지 않고 바이트를 버린다
                    if (!Session.unlocked) {
                        bytes.fill(0)
                        return@post
                    }
                    Session.pendingImportBytes = bytes
                    askImportPassword()
                }
            } catch (e: Throwable) {
                main.post {
                    if (Session.unlocked) showAlertText(getString(R.string.backup_import_failed, e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    private fun askImportPassword() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(8), dp(22), dp(4)) }
        val pw = backupPasswordEdit(getString(R.string.backup_password_hint))
        col.addView(pw, lpMatch())
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.backup_import_password_title)
            .setMessage(R.string.backup_import_password_message)
            .setView(col)
            .setPositiveButton(R.string.backup_action_import, null)
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val p = pw.text.toString()
                if (p.isEmpty()) {
                    pw.error = getString(R.string.backup_password_hint)
                    return@setOnClickListener
                }
                dlg.dismiss()
                runImportDecrypt(p.toCharArray())
            }
        }
        dlg.setOnDismissListener { shownDialogs.remove(dlg) }
        dlg.setOnCancelListener { clearPendingImportBytes() }
        dlg.show()
        protectPasswordDialog(dlg)
        shownDialogs.add(dlg)
    }

    private fun runImportDecrypt(password: CharArray) {
        val bytes = Session.pendingImportBytes ?: return
        showProgressDialog(getString(R.string.backup_import_progress_title), getString(R.string.backup_import_progress_message))
        worker.execute {
            try {
                val plain = BackupCrypto.decrypt(bytes, password)
                password.fill('\u0000')
                val archive = ArchiveCodec.decodeArchive(plain)
                main.post {
                    dismissProgressDialog()
                    clearPendingImportBytes()
                    // v1.5.4: 복호화하는 사이 앱이 잠겼으면 잠금 화면 위에 복원 확인 창을 띄우지 않는다
                    if (!Session.unlocked) return@post
                    if (archive.memos.isEmpty() && archive.photos.isEmpty() && archive.tagGroups.isEmpty()) {
                        showAlertText(getString(R.string.backup_import_empty))
                    } else {
                        confirmRestore(archive)
                    }
                }
            } catch (_: WrongBackupPasswordException) {
                password.fill('\u0000')
                main.post {
                    dismissProgressDialog()
                    clearPendingImportBytes()
                    if (Session.unlocked) showAlertText(getString(R.string.backup_import_wrong_password))
                }
            } catch (e: Throwable) {
                password.fill('\u0000')
                main.post {
                    dismissProgressDialog()
                    clearPendingImportBytes()
                    if (Session.unlocked) showAlertText(getString(R.string.backup_import_failed, e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    private fun confirmRestore(archive: ArchiveData) {
        val base = getString(R.string.backup_import_confirm_message, archive.memos.size, archive.photos.size)
        // v1.3.0: 그룹이 들어 있는 백업이면 그룹도 함께 복원된다고 알려 준다 (옛 백업은 기존 그룹을 건드리지 않는다)
        val msg = if (archive.tagGroups.isNotEmpty()) {
            base + "\n\n" + getString(R.string.backup_import_confirm_groups, archive.tagGroups.size)
        } else base
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.backup_import_confirm_title)
            .setMessage(msg)
            .setPositiveButton(R.string.backup_restore) { _, _ -> runRestore(archive) }
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.show()
        track(dlg)
    }

    private fun runRestore(archive: ArchiveData) {
        showProgressDialog(getString(R.string.backup_restore_progress_title), getString(R.string.backup_restore_progress_message))
        worker.execute {
            try {
                val safeMemos = archive.memos.filter { m -> VaultStore.isSafeId(m.id) && m.photos.all { VaultStore.isSafeId(it.id) } }
                val safePhotos = archive.photos.filter { VaultStore.isSafeId(it.id) }
                val incomingPhotoBytes = HashMap<String, ByteArray>(safePhotos.size)
                for (p in safePhotos) incomingPhotoBytes[p.id] = p.bytes

                // v1.5.5: 중복 방지 병합 — 같은 ID 는 더 최근 수정(updatedAt 이 큼)만 반영하고,
                // 다른 ID 라도 제목·본문·사진 내용이 같으면 추가하지 않는다.
                // 기존 금고 사진 바이트는 제목·본문·사진 개수가 같은 후보가 있을 때만 읽는다.
                val existing = vault.loadMemos()
                val result = MemoDedup.merge(
                    existing = existing,
                    incoming = safeMemos,
                    incomingPhotos = incomingPhotoBytes,
                    existingPhotoLoader = { id -> try { vault.readPhoto(id) } catch (_: Throwable) { null } }
                )

                // 새로 추가되거나 수정된 메모가 참조하는 사진만 저장한다 (기존 메모·사진은 그대로)
                val savePhotoIds = result.addedPhotoIds.toHashSet()
                for (p in safePhotos) if (p.id in savePhotoIds) vault.savePhoto(p.id, p.bytes)
                for (m in result.added) vault.saveMemo(m)
                for (m in result.updated) vault.saveMemo(m)
                // 수정으로 더 이상 쓰지 않게 된 사진 파일 정리 (수정된 메모가 있을 때만)
                if (result.updated.isNotEmpty()) {
                    try {
                        vault.deleteOrphanPhotos(result.merged.flatMap { it.photoIds }.toSet())
                    } catch (_: Throwable) {
                    }
                }

                // v1.3.0: 카테고리 그룹 복원 — 옛 백업(v1.0~v1.2)에는 그룹이 없으므로 기존 그룹을 그대로 둔다
                // v1.5.5: 같은 ID 면 수정된 내용만 반영, 다른 ID 라도 이름+태그가 같으면 중복으로 추가하지 않는다
                val incomingGroups = archive.tagGroups.filter { TagGroups.isValidId(it.id) && it.name.isNotBlank() }
                val existingGroups = vault.loadTagGroups()
                val mergedGroups = TagGroups.merge(existingGroups, incomingGroups)
                if (incomingGroups.isNotEmpty() && mergedGroups != existingGroups) vault.saveTagGroups(mergedGroups)

                // v1.5.5: 사용자 지정 메모 순서 복원 — 백업 순서 그대로 + 백업에 없던 로컬 전용 메모는 뒤에
                val existingOrder = vault.loadMemoOrder()
                val finalOrder = MemoDedup.restoreMemoOrder(existingOrder, archive.memoOrder, result.merged)
                if (finalOrder != existingOrder) vault.saveMemoOrder(finalOrder)

                main.post {
                    dismissProgressDialog()
                    memos.clear()
                    memos.addAll(result.merged)
                    if (incomingGroups.isNotEmpty()) {
                        tagGroups.clear()
                        tagGroups.addAll(mergedGroups)
                    }
                    memoOrder = finalOrder
                    for (m in result.updated) translator.evictMemo(m.id)
                    for (m in result.updated) for (p in m.photoIds) thumbCache.remove(p)
                    val addedCount = result.added.size
                    val updatedCount = result.updated.size
                    val skippedCount = result.skippedDuplicates
                    val toast = when {
                        updatedCount > 0 -> getString(R.string.backup_import_success_updated, addedCount, updatedCount, skippedCount)
                        addedCount == 0 && skippedCount > 0 -> getString(R.string.backup_import_all_duplicates, skippedCount)
                        else -> getString(R.string.backup_import_success, addedCount, skippedCount)
                    }
                    showToast(toast)
                    showList()
                }
            } catch (e: Throwable) {
                main.post {
                    dismissProgressDialog()
                    showAlertText(getString(R.string.backup_import_failed, e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    // ---------------------------------------------------------------- v1.5.5 중복 메모 정리 (설정)

    /**
     * 기존 금고에 이미 2개씩 생긴 중복 메모를 찾아 정리한다.
     * - 먼저 지금 화면 순서(사용자 지정 순서)로 목록을 만들고 같은 지문([MemoDedup])으로 중복만 찾는다 (바꾸지 않음).
     * - 중복이 없으면 안내만, 있으면 확인 창을 띄운 뒤 사용자가 확인했을 때만 지운다.
     */
    private fun runDuplicateCleanupFlow() {
        showProgressDialog(getString(R.string.dedup_scan_title), getString(R.string.dedup_scan_message))
        worker.execute {
            try {
                val loaded = vault.loadMemos()
                val loadedOrder = MemoOrder.prune(vault.loadMemoOrder(), loaded.map { it.id })
                val ordered = MemoOrder.applyOrder(loaded, loadedOrder)
                val plan = MemoDedup.planDuplicateCleanup(ordered) { id ->
                    try {
                        vault.readPhoto(id)
                    } catch (_: Throwable) {
                        null
                    }
                }
                main.post {
                    dismissProgressDialog()
                    if (!Session.unlocked) return@post
                    if (plan.isEmpty) {
                        showAlertText(getString(R.string.dedup_none_title), getString(R.string.dedup_none))
                    } else {
                        confirmDuplicateCleanup(plan)
                    }
                }
            } catch (e: Throwable) {
                main.post {
                    dismissProgressDialog()
                    if (Session.unlocked) showAlertText(getString(R.string.dedup_failed_title), getString(R.string.dedup_failed, e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    private fun confirmDuplicateCleanup(plan: com.jihoon.safememo.core.DuplicateCleanupPlan) {
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.dedup_confirm_title)
            .setMessage(getString(R.string.dedup_confirm_message, plan.duplicateCount))
            .setPositiveButton(R.string.dedup_confirm_positive) { _, _ -> runDuplicateCleanup(plan) }
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.show()
        track(dlg)
    }

    private fun runDuplicateCleanup(plan: com.jihoon.safememo.core.DuplicateCleanupPlan) {
        showProgressDialog(getString(R.string.dedup_progress_title), getString(R.string.dedup_progress_message))
        worker.execute {
            try {
                for (id in plan.removedIds) vault.deleteMemo(id)
                for (pid in plan.removedPhotoIds) vault.deletePhoto(pid)
                val remainingIds = plan.kept.map { it.id }
                val nextOrder = MemoOrder.prune(vault.loadMemoOrder(), remainingIds)
                vault.saveMemoOrder(nextOrder)
                main.post {
                    dismissProgressDialog()
                    memos.clear()
                    memos.addAll(plan.kept)
                    memoOrder = nextOrder
                    pruneGroupMemoIdsAfterRemoval(plan.removedIds)
                    for (id in plan.removedIds) translator.evictMemo(id)
                    for (pid in plan.removedPhotoIds) thumbCache.remove(pid)
                    showToast(getString(R.string.dedup_done, plan.duplicateCount))
                    showSettings()
                }
            } catch (e: Throwable) {
                main.post {
                    dismissProgressDialog()
                    showAlertText(getString(R.string.dedup_failed_title), getString(R.string.dedup_failed, e.message ?: e.javaClass.simpleName))
                }
            }
        }
    }

    // ---------------------------------------------------------------- GitHub self-update

    private fun checkForUpdate() {
        if (updateCheckInProgress) return
        updateCheckInProgress = true
        showProgressDialog(getString(R.string.update_checking_title), getString(R.string.update_checking_message))
        AppUpdateManager.check { info, err ->
            if (info != null && AppUpdateManager.isNewer(this, info)) {
                // 새 버전이 있으면 바로 업데이트 창을 띄우고, 아이콘 목록은 뒤에서 조용히 새로 고친다
                updateCheckInProgress = false
                dismissProgressDialog()
                AppUpdateManager.fetchIcons { remote, _ ->
                    if (remote != null && !isFinishing) applyRemoteIcons(remote)
                }
                showUpdateAvailable(info)
                return@check
            }
            // v1.4.7: 업데이트 확인과 같은 버튼으로 GitHub 의 제목 옆 아이콘 목록(releases/icons.json)도 새로 고친다
            AppUpdateManager.fetchIcons { remote, iconErr ->
                updateCheckInProgress = false
                dismissProgressDialog()
                val iconLine = if (remote != null) applyRemoteIcons(remote)
                else getString(R.string.icons_refresh_failed, iconErr ?: "error")
                if (info == null) {
                    showAlertText(getString(R.string.update_check_failed, err ?: "error"), iconLine)
                    return@fetchIcons
                }
                showAlertText(
                    getString(R.string.update_up_to_date_title),
                    getString(R.string.update_up_to_date_message, AppUpdateManager.currentVersionName(this)) + "\n\n" + iconLine
                )
            }
        }
    }

    private fun showUpdateAvailable(info: UpdateInfo) {
        val notes = info.notes(resolvedLanguage())
        val msg = getString(
            R.string.update_available_message,
            AppUpdateManager.currentVersionName(this),
            info.latestVersionName,
            notes
        )
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.update_available_title)
            .setMessage(msg)
            .setPositiveButton(R.string.update_now) { _, _ -> requestDownloadWithPermission(info) }
            .setNegativeButton(R.string.update_later, null)
            .create()
        dlg.show()
        track(dlg)
    }

    private fun showPermissionDialog(info: UpdateInfo) {
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.update_permission_title)
            .setMessage(R.string.update_permission_message)
            .setPositiveButton(R.string.update_permission_go) { _, _ ->
                onReturnFromInstallSettings = {
                    if (AppUpdateManager.canInstallPackages(this)) startUpdateDownload(info) else showPermissionDialog(info)
                }
                Session.skipAutoLock++
                AppUpdateManager.openInstallPermissionSettings(this)
            }
            .setNegativeButton(R.string.common_cancel, null)
            .create()
        dlg.show()
        track(dlg)
    }

    private fun requestDownloadWithPermission(info: UpdateInfo) {
        if (!UpdateSecurity.isAllowedApkUrl(info.apkUrl)) {
            showAlertText(getString(R.string.update_insecure_url))
            return
        }
        if (!AppUpdateManager.canInstallPackages(this)) {
            showPermissionDialog(info)
        } else {
            startUpdateDownload(info)
        }
    }

    private fun startUpdateDownload(info: UpdateInfo) {
        if (updateDownloadInProgress) return
        updateDownloadInProgress = true
        showProgressDialog(
            getString(R.string.update_downloading_title, 0),
            getString(R.string.update_downloading_message),
            indeterminate = false
        )
        AppUpdateManager.download(
            this,
            info,
            onProgress = { pct ->
                progressTitleView?.text = getString(R.string.update_downloading_title, pct)
                progressBarView?.progress = pct
            },
            onDone = { file, err ->
                updateDownloadInProgress = false
                dismissProgressDialog()
                if (file == null) {
                    showAlertText(getString(R.string.update_download_failed, err ?: "error"))
                } else {
                    pendingApkFile = file
                    showInstallReady(info)
                }
            }
        )
    }

    private fun showInstallReady(info: UpdateInfo) {
        val file = pendingApkFile ?: return
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.update_ready_title)
            .setMessage(getString(R.string.update_ready_message, info.latestVersionName))
            .setPositiveButton(R.string.update_install) { _, _ -> installWithPermission(info, file) }
            .setNegativeButton(R.string.update_later, null)
            .create()
        dlg.show()
        track(dlg)
    }

    private fun installWithPermission(info: UpdateInfo, file: File) {
        if (!AppUpdateManager.canInstallPackages(this)) {
            val dlg = AlertDialog.Builder(this)
                .setTitle(R.string.update_permission_title)
                .setMessage(R.string.update_permission_message)
                .setPositiveButton(R.string.update_permission_go) { _, _ ->
                    onReturnFromInstallSettings = {
                        if (AppUpdateManager.canInstallPackages(this)) showInstallReady(info) else installWithPermission(info, file)
                    }
                    Session.skipAutoLock++
                    AppUpdateManager.openInstallPermissionSettings(this)
                }
                .setNegativeButton(R.string.common_cancel, null)
                .create()
            dlg.show()
            track(dlg)
            return
        }
        Session.skipAutoLock++
        val ok = AppUpdateManager.install(this, file)
        if (!ok) {
            if (Session.skipAutoLock > 0) Session.skipAutoLock--
            showAlertText(getString(R.string.update_install_failed))
        }
    }

    // ---------------------------------------------------------------- activity results

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_PICK_PHOTOS -> {
                if (resultCode == RESULT_OK && data != null) handlePickedPhotos(data)
            }
            REQ_EXPORT_BACKUP -> {
                Session.exportPickerOpen = false
                val uri = data?.data
                if (resultCode == RESULT_OK && uri != null) {
                    runExport(uri)
                } else {
                    clearPendingBackupPassword()
                }
            }
            REQ_IMPORT_BACKUP -> {
                Session.importPickerOpen = false
                val uri = data?.data
                if (resultCode == RESULT_OK && uri != null) readImportFile(uri)
            }
        }
    }
}
