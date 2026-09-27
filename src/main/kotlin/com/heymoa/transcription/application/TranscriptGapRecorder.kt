package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptGap
import org.slf4j.LoggerFactory
import java.util.EnumMap

/**
 * 부착 하나가 남기는 전사 공백 (D-15).
 *
 * **모았다가 [flush] 에 쓴다.** 밀린 조각은 초에 열 개씩 오므로 조각마다 쓰면 DB 쓰기와 로그 줄이 초 단위로 난다.
 * 겹치거나 맞닿는 구간은 이미 쓴 행이라도 그 행을 늘린다. 떨어진 구간은 앞이든 뒤든 새 행이다. 못 쓰면 들고 있다가 다음 [flush] 에 다시 쓴다.
 *
 * **DB 는 잠금 밖에서 쓴다.** [add] 는 늦은 조각을 받는 수신 스레드가 부른다 — 쓰기를 잠금 안에서 기다리면 그 뒤 오디오(S3)까지 멈춘다.
 */
class TranscriptGapRecorder(
    private val sessionId: String,
    private val epoch: Int,
    private val repository: TranscriptGapRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val latest = EnumMap<TranscriptGap.Kind, TranscriptGap>(TranscriptGap.Kind::class.java)
    private val unsaved = LinkedHashSet<TranscriptGap>()

    /** 행이 있는 공백. 없는 채 쓰기에 실패한 엔티티는 TSID 를 받았을 수 있어 다시 쓰면 merge 가 없는 행을 찾다 실패한다. */
    private val persisted = HashSet<TranscriptGap>()
    private var closed = false

    /** [flush] 둘이 같은 엔티티를 겹쳐 쓰지 않게 한다. [add] 는 이것을 안 기다린다. */
    private val flushing = Any()

    /** 이 종류의 가장 뒤 행 기준으로 새로 덮은 길이(ms)를 돌려준다. */
    fun add(kind: TranscriptGap.Kind, fromMs: Long, toMs: Long): Long {
        if (toMs <= fromMs) return 0
        val (added, flushNow) = synchronized(this) {
            val last = latest[kind]
            val lengthBefore = last?.let { it.endedAtMs - it.startedAtMs } ?: 0
            val extended = last?.takeIf { it.extend(fromMs, toMs) }
            val gap = extended
                ?: TranscriptGap.create(sessionId, epoch, kind, fromMs, toMs).also {
                    // 늦게 온 앞 구간이 가장 뒤 행을 밀어내면, 그 뒤로 이어지는 구간이 새 행으로 쪼개진다
                    if (last == null || it.endedAtMs > last.endedAtMs) latest[kind] = it
                }
            unsaved += gap
            val added = if (extended != null) gap.endedAtMs - gap.startedAtMs - lengthBefore else toMs - fromMs
            added to closed
        }
        // 부착이 끝난 뒤에도 업체 갈래가 마지막 스트림을 버리며 알린다
        if (flushNow) flush()
        return added
    }

    fun flush() = synchronized(flushing) {
        val batch = synchronized(this) { unsaved.toList().also { unsaved.clear() } }
        batch.forEachIndexed { index, gap ->
            try {
                repository.save(gap)
            } catch (exception: Exception) {
                log.warn(
                    "전사 공백 기록 실패, 들고 있다가 다시 씁니다: sessionId={}, exception={}",
                    sessionId,
                    exception.javaClass.simpleName,
                )
                synchronized(this) { batch.drop(index).forEach(::requeue) }
                return
            }
            synchronized(this) { persisted += gap }
            log.info(
                "전사 공백 기록: sessionId={}, epoch={}, kind={}, fromMs={}, toMs={}",
                sessionId,
                epoch,
                gap.kind.name.lowercase(),
                gap.startedAtMs,
                gap.endedAtMs,
            )
        }
    }

    /** 행이 없으면 값만 옮긴 새 엔티티로 바꿔 둔다. 쓰는 사이 [add] 가 늘린 끝도 여기서 같이 옮긴다. */
    private fun requeue(gap: TranscriptGap) {
        if (gap in persisted) {
            unsaved += gap
            return
        }
        val fresh = TranscriptGap.create(sessionId, epoch, gap.kind, gap.startedAtMs, gap.endedAtMs)
        if (latest[gap.kind] === gap) latest[gap.kind] = fresh
        unsaved -= gap
        unsaved += fresh
    }

    @Synchronized
    fun hasUnsaved(): Boolean = unsaved.isNotEmpty()

    fun close() {
        synchronized(this) { closed = true }
        flush()
    }
}
