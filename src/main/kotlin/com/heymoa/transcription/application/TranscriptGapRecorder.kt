package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptGap
import org.slf4j.LoggerFactory
import java.util.EnumMap

/**
 * 부착 하나가 남기는 전사 공백 (D-15).
 *
 * **모았다가 [flush] 에 쓴다.** 밀린 조각은 초에 열 개씩 오므로 조각마다 쓰면 DB 쓰기와 로그 줄이 초 단위로 난다.
 * 겹치거나 맞닿는 구간은 이미 쓴 행이라도 그 행을 늘린다. 떨어진 구간은 앞이든 뒤든 새 행이다. 못 쓰면 들고 있다가 다음 [flush] 에 다시 쓴다.
 */
class TranscriptGapRecorder(
    private val sessionId: String,
    private val epoch: Int,
    private val repository: TranscriptGapRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val latest = EnumMap<TranscriptGap.Kind, TranscriptGap>(TranscriptGap.Kind::class.java)
    private val unsaved = LinkedHashSet<TranscriptGap>()
    private var closed = false

    @Synchronized
    fun add(kind: TranscriptGap.Kind, fromMs: Long, toMs: Long) {
        if (toMs <= fromMs) return
        val last = latest[kind]
        val gap = last?.takeIf { it.extend(fromMs, toMs) }
            ?: TranscriptGap.create(sessionId, epoch, kind, fromMs, toMs).also {
                // 늦게 온 앞 구간이 가장 뒤 행을 밀어내면, 그 뒤로 이어지는 구간이 새 행으로 쪼개진다
                if (last == null || it.endedAtMs > last.endedAtMs) latest[kind] = it
            }
        unsaved += gap
        // 부착이 끝난 뒤에도 업체 갈래가 마지막 스트림을 버리며 알린다
        if (closed) flush()
    }

    @Synchronized
    fun flush() {
        val iterator = unsaved.iterator()
        while (iterator.hasNext()) {
            val gap = iterator.next()
            try {
                repository.save(gap)
            } catch (exception: Exception) {
                log.warn(
                    "전사 공백 기록 실패, 들고 있다가 다시 씁니다: sessionId={}, exception={}",
                    sessionId,
                    exception.javaClass.simpleName,
                )
                return
            }
            iterator.remove()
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

    @Synchronized
    fun hasUnsaved(): Boolean = unsaved.isNotEmpty()

    @Synchronized
    fun close() {
        closed = true
        flush()
    }
}
