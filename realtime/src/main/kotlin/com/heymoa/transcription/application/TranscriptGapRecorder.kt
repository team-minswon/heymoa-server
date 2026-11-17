package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptGap
import org.slf4j.LoggerFactory
import java.util.EnumMap

class TranscriptGapRecorder(
    private val sessionId: String,
    private val epoch: Int,
    private val repository: TranscriptGapRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val latest = EnumMap<TranscriptGap.Kind, TranscriptGap>(TranscriptGap.Kind::class.java)
    private val unsaved = LinkedHashSet<TranscriptGap>()
    private var closed = false
    private var discarded = false

    private val flushing = Any()

    fun add(kind: TranscriptGap.Kind, fromMs: Long, toMs: Long): Long {
        if (toMs <= fromMs) return 0
        val (added, flushNow) = synchronized(this) {
            if (discarded) return 0
            val last = latest[kind]
            val lengthBefore = last?.let { it.endedAtMs - it.startedAtMs } ?: 0
            val extended = last?.takeIf { it.extend(fromMs, toMs) }
            val gap = extended
                ?: TranscriptGap.create(sessionId, epoch, kind, fromMs, toMs).also {
                    if (last == null || it.endedAtMs > last.endedAtMs) latest[kind] = it
                }
            unsaved += gap
            val added = if (extended != null) gap.endedAtMs - gap.startedAtMs - lengthBefore else toMs - fromMs
            added to closed
        }
        if (flushNow) flush()
        return added
    }

    fun flush(): Unit = synchronized(flushing) {
        val batch = synchronized(this) { unsaved.toList().also { unsaved.clear() } }
        batch.forEachIndexed { index, gap ->
            if (synchronized(this) { discarded }) return
            val saved = try {
                repository.save(gap)
            } catch (exception: Exception) {
                log.warn(
                    "전사 공백 기록 실패: sessionId={}, exception={}",
                    sessionId,
                    exception.javaClass.simpleName,
                )
                synchronized(this) { if (!discarded) unsaved += batch.drop(index) }
                return
            }
            if (saved == null) {
                log.info("전사 공백 기록 건너뜀: sessionId={}, reason=session_deleted", sessionId)
                discardUnlocked()
                return
            }
            synchronized(this) { adopt(gap, saved) }
            log.info(
                "전사 공백 기록: sessionId={}, epoch={}, kind={}, fromMs={}, toMs={}",
                sessionId,
                epoch,
                saved.kind.name.lowercase(),
                saved.startedAtMs,
                saved.endedAtMs,
            )
        }
    }

    private fun adopt(gap: TranscriptGap, saved: TranscriptGap) {
        if (saved === gap) return
        val grown = gap.startedAtMs != saved.startedAtMs || gap.endedAtMs != saved.endedAtMs
        if (grown) saved.extend(gap.startedAtMs, gap.endedAtMs)
        unsaved -= gap
        if (grown) unsaved += saved
        if (latest[gap.kind] === gap) latest[gap.kind] = saved
    }

    @Synchronized
    fun hasUnsaved(): Boolean = unsaved.isNotEmpty()

    fun discard() = synchronized(flushing) { discardUnlocked() }

    private fun discardUnlocked() = synchronized(this) {
        discarded = true
        unsaved.clear()
        latest.clear()
    }

    fun close() {
        synchronized(this) { closed = true }
        flush()
    }
}
