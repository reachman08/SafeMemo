package com.jihoon.safememo

import android.os.Handler
import android.os.Looper
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.jihoon.safememo.core.MemoRecord
import com.jihoon.safememo.core.TranslationPolicy
import java.util.ArrayDeque

/**
 * v1.5.0: Google ML Kit **온디바이스(오프라인)** 번역 관리자.
 *
 * 개인정보 규칙:
 * - 번역은 휴대폰 안에서만 실행된다. **메모 글은 어떤 서버로도 전송되지 않는다** (ML Kit 온디바이스 번역 엔진).
 * - 네트워크는 처음 한 번 번역 언어 모델 파일을 내려받을 때만 쓴다 (이때도 메모 내용은 보내지 않음).
 * - **잠긴·비밀 메모(memo.isLocked)는 requestMemo/cached 에서 무조건 null** — 번역 캐시에도 남지 않는다.
 * - 번역 결과는 메모리 캐시에만 둔다(디스크에 평문 번역을 쓰지 않음). 원본 메모 레코드·백업은 절대 바꾸지 않는다.
 * - 캐시 키 = memoId + updatedAt + targetLang — 메모를 고치거나 언어를 바꾸면 자동으로 새로 번역한다.
 *
 * 스레드: 공개 메서드와 ML Kit Task 리스너는 모두 메인 스레드에서 동작한다고 가정한다
 * (ML Kit 의 기본 Task 리스너는 메인이므로 UI 갱신과 그대로 맞물린다).
 */
class OnDeviceTranslatorManager {

    data class TranslatedMemo(
        val key: String,
        val memoId: String,
        val updatedAt: Long,
        val targetLang: String,
        val sourceTitle: String,
        val sourceBody: String,
        val title: String,
        val body: String,
        val titleTranslated: Boolean,
        val bodyTranslated: Boolean
    ) {
        fun displayTitle(original: String): String = if (titleTranslated && title.isNotEmpty()) title else original
        fun displayBody(original: String): String = if (bodyTranslated) body else original
        val anyTranslated: Boolean get() = titleTranslated || bodyTranslated
    }

    data class Status(
        val working: Boolean,
        val downloading: Boolean,
        val pending: Int,
        val error: Boolean
    )

    /** 번역 1건이 끝나면 메인 스레드에서 불린다 */
    var onMemoTranslated: ((TranslatedMemo) -> Unit)? = null

    /** 대기/다운로드/오류 상태가 바뀌면 메인 스레드에서 불린다 */
    var onStatusChanged: (() -> Unit)? = null

    private data class Job(
        val key: String,
        val memoId: String,
        val updatedAt: Long,
        val targetLang: String,
        val sourceTitle: String,
        val sourceBody: String,
        val titleText: String?,
        val bodyText: String?,
        val titleSrc: String?,
        val bodySrc: String?
    )

    private val main = Handler(Looper.getMainLooper())
    private val cache = LinkedHashMap<String, TranslatedMemo>()
    private val failedKeys = LinkedHashSet<String>()
    private val queue = ArrayDeque<Job>()
    private val inFlightKeys = HashSet<String>()
    private val translators = HashMap<String, Translator>()

    private var activeJob: Job? = null
    private var epoch = 0
    private var downloadingNow = false
    private var downloadProbe: Runnable? = null
    private var lastError: String? = null

    // ---------------------------------------------------------------- 공개 API

    /**
     * 이미 번역된 캐시가 있으면 돌려주고, 없으면 대기열에 넣는다.
     * 잠긴 메모는 언제나 null (번역하지도 저장하지도 않는다).
     */
    fun requestMemo(memo: MemoRecord, targetLang: String): TranslatedMemo? {
        if (memo.isLocked) return null
        return requestTexts(memo.id, memo.updatedAt, targetLang, memo.title, memo.body, force = false)
    }

    /** 목록 카드용 — 캐시된 번역만 조회. 잠긴 메모는 언제나 null */
    fun cached(memo: MemoRecord, targetLang: String): TranslatedMemo? {
        if (memo.isLocked) return null
        return cache[TranslationPolicy.cacheKey(memo.id, memo.updatedAt, targetLang)]
    }

    fun cachedByKey(key: String?): TranslatedMemo? = if (key == null) null else cache[key]

    /**
     * 임의의 제목+본문 번역 요청 (편집기·목록 공용). 키는 memoId+updatedAt+targetLang.
     * force=true 이면 이전에 실패했던 키도 다시 시도한다.
     */
    fun requestTexts(
        memoId: String,
        updatedAt: Long,
        targetLang: String,
        title: String,
        body: String,
        force: Boolean = false
    ): TranslatedMemo? {
        val target = TranslationPolicy.normalizeLang(targetLang) ?: return null
        val key = TranslationPolicy.cacheKey(memoId, updatedAt, target)
        cache[key]?.let { return it }
        if (force) failedKeys.remove(key)
        if (key in failedKeys || key in inFlightKeys) return null
        val titleSrc = if (TranslationPolicy.shouldTranslateField(title, target)) TranslationPolicy.detectLanguage(title) else null
        val bodySrc = if (TranslationPolicy.shouldTranslateField(body, target)) TranslationPolicy.detectLanguage(body) else null
        if (titleSrc == null && bodySrc == null) return null
        val job = Job(
            key = key,
            memoId = memoId,
            updatedAt = updatedAt,
            targetLang = target,
            sourceTitle = title,
            sourceBody = body,
            titleText = if (titleSrc != null) title else null,
            bodyText = if (bodySrc != null) body else null,
            titleSrc = titleSrc,
            bodySrc = bodySrc
        )
        queue.addLast(job)
        inFlightKeys.add(key)
        notifyStatus()
        pump()
        return null
    }

    fun status(): Status = Status(
        working = activeJob != null || queue.isNotEmpty(),
        downloading = downloadingNow,
        pending = (if (activeJob != null) 1 else 0) + queue.size,
        error = lastError != null && activeJob == null && queue.isEmpty()
    )

    /** 실패 표시를 지우고 다시 시도할 수 있게 한다 */
    fun retryFailed() {
        failedKeys.clear()
        lastError = null
        notifyStatus()
    }

    /** 메모 1개에 대한 캐시·실패 기록을 지운다 (수정·삭제·잠금 저장 직후) */
    fun evictMemo(memoId: String) {
        cache.entries.removeAll { it.value.memoId == memoId }
        failedKeys.removeAll { it.contains("|$memoId|") }
    }

    /** 모든 번역 캐시를 비운다 (자동 번역 끔·잠금 시) */
    fun clearCache() {
        epoch++
        cancelDownloadProbe()
        cache.clear()
        failedKeys.clear()
        queue.clear()
        inFlightKeys.clear()
        activeJob = null
        lastError = null
        notifyStatus()
    }

    fun close() {
        epoch++
        cancelDownloadProbe()
        queue.clear()
        inFlightKeys.clear()
        cache.clear()
        failedKeys.clear()
        activeJob = null
        for (t in translators.values) {
            try {
                t.close()
            } catch (_: Throwable) {
            }
        }
        translators.clear()
    }

    // ---------------------------------------------------------------- 작업 처리

    private fun pump() {
        if (activeJob != null) return
        val job = queue.pollFirst() ?: return
        activeJob = job
        notifyStatus()
        runJob(job)
    }

    private fun runJob(job: Job) {
        val myEpoch = epoch
        val titleText = job.titleText
        val titleSrc = job.titleSrc
        if (titleText == null || titleSrc == null) {
            runBodyStep(job, myEpoch, null)
            return
        }
        translateField(titleSrc, job.targetLang, titleText) { outTitle, err ->
            if (myEpoch != epoch) return@translateField
            if (err != null) {
                failJob(job, myEpoch, err)
            } else {
                runBodyStep(job, myEpoch, outTitle)
            }
        }
    }

    private fun runBodyStep(job: Job, myEpoch: Int, outTitle: String?) {
        val bodyText = job.bodyText
        val bodySrc = job.bodySrc
        if (bodyText == null || bodySrc == null) {
            completeJob(job, myEpoch, outTitle, null)
            return
        }
        translateField(bodySrc, job.targetLang, bodyText) { outBody, err ->
            if (myEpoch != epoch) return@translateField
            if (err != null) {
                failJob(job, myEpoch, err)
            } else {
                completeJob(job, myEpoch, outTitle, outBody)
            }
        }
    }

    private fun completeJob(job: Job, myEpoch: Int, outTitle: String?, outBody: String?) {
        if (myEpoch != epoch) return
        val tr = TranslatedMemo(
            key = job.key,
            memoId = job.memoId,
            updatedAt = job.updatedAt,
            targetLang = job.targetLang,
            sourceTitle = job.sourceTitle,
            sourceBody = job.sourceBody,
            title = outTitle ?: job.sourceTitle,
            body = outBody ?: job.sourceBody,
            titleTranslated = outTitle != null,
            bodyTranslated = outBody != null
        )
        cache[job.key] = tr
        // 같은 메모의 옛 버전(수정 전·다른 언어) 번역은 메모리에서 정리
        cache.entries.removeAll { it.value.memoId == job.memoId && it.key != job.key }
        inFlightKeys.remove(job.key)
        activeJob = null
        lastError = null
        notifyStatus()
        onMemoTranslated?.invoke(tr)
        pump()
    }

    private fun failJob(job: Job, myEpoch: Int, err: Throwable) {
        if (myEpoch != epoch) return
        cancelDownloadProbe()
        inFlightKeys.remove(job.key)
        failedKeys.add(job.key)
        lastError = err.message ?: err.javaClass.simpleName
        activeJob = null
        notifyStatus()
        pump()
    }

    private fun translateField(src: String, tgt: String, text: String, onDone: (String?, Throwable?) -> Unit) {
        val translator = translatorFor(src, tgt)
        if (translator == null) {
            onDone(null, IllegalStateException("unsupported language pair"))
            return
        }
        val myEpoch = epoch
        // 모델이 이미 있으면 즉시 끝나므로, 0.5초 넘게 걸릴 때만 '모델 내려받는 중' 상태를 띄운다
        beginDownloadProbe()
        try {
            translator.downloadModelIfNeeded(DOWNLOAD_CONDITIONS)
                .addOnSuccessListener {
                    if (myEpoch != epoch) return@addOnSuccessListener
                    cancelDownloadProbe()
                    notifyStatus()
                    val chunks = TranslationPolicy.chunkText(text)
                    translateChunks(translator, chunks, 0, StringBuilder(), myEpoch, onDone)
                }
                .addOnFailureListener { e ->
                    if (myEpoch != epoch) return@addOnFailureListener
                    cancelDownloadProbe()
                    notifyStatus()
                    onDone(null, e)
                }
        } catch (e: Throwable) {
            cancelDownloadProbe()
            onDone(null, e)
        }
    }

    private fun translateChunks(
        translator: Translator,
        chunks: List<String>,
        index: Int,
        acc: StringBuilder,
        myEpoch: Int,
        onDone: (String?, Throwable?) -> Unit
    ) {
        if (myEpoch != epoch) return
        if (index >= chunks.size) {
            onDone(acc.toString().trim(), null)
            return
        }
        try {
            translator.translate(chunks[index])
                .addOnSuccessListener { result ->
                    if (myEpoch != epoch) return@addOnSuccessListener
                    if (index > 0) acc.append("\n")
                    acc.append(result ?: chunks[index])
                    translateChunks(translator, chunks, index + 1, acc, myEpoch, onDone)
                }
                .addOnFailureListener { e ->
                    if (myEpoch != epoch) return@addOnFailureListener
                    onDone(null, e)
                }
        } catch (e: Throwable) {
            onDone(null, e)
        }
    }

    private fun translatorFor(src: String, tgt: String): Translator? {
        val s = mlLang(src) ?: return null
        val t = mlLang(tgt) ?: return null
        if (s == t) return null
        val key = "$s->$t"
        translators[key]?.let { return it }
        return try {
            val created = Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(s)
                    .setTargetLanguage(t)
                    .build()
            )
            translators[key] = created
            created
        } catch (_: Throwable) {
            null
        }
    }

    private fun mlLang(tag: String): String? = when (TranslationPolicy.normalizeLang(tag)) {
        TranslationPolicy.LANG_KO -> TranslateLanguage.KOREAN
        TranslationPolicy.LANG_JA -> TranslateLanguage.JAPANESE
        TranslationPolicy.LANG_EN -> TranslateLanguage.ENGLISH
        else -> null
    }

    private fun beginDownloadProbe() {
        cancelDownloadProbe()
        val probe = Runnable {
            if (activeJob != null) {
                downloadingNow = true
                notifyStatus()
            }
        }
        downloadProbe = probe
        main.postDelayed(probe, 500L)
    }

    private fun cancelDownloadProbe() {
        downloadProbe?.let { main.removeCallbacks(it) }
        downloadProbe = null
        downloadingNow = false
    }

    private fun notifyStatus() {
        onStatusChanged?.invoke()
    }

    companion object {
        /** Wi-Fi 제한 없이(모바일 데이터 포함) 모델 파일만 내려받는다 — 메모 글은 전송하지 않음 */
        private val DOWNLOAD_CONDITIONS: DownloadConditions = DownloadConditions.Builder().build()
    }
}
