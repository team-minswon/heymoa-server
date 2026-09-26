package com.heymoa.transcription.domain

import java.time.Duration
import java.time.Instant

/**
 * 한 세션의 조각을 모아 S3 오브젝트 하나로 만든다 (APP-416).
 *
 * **순수 계산이다** — S3 도 DB 도 시계도 모른다. 시각은 인자로 받는다. 적재의 판단(언제 자르나,
 * 무엇을 버리나)이 전부 여기 있고 네트워크가 섞이지 않아야 그 판단을 테스트할 수 있다.
 *
 * 자르는 이유가 둘이다.
 *
 * ```
 * 시간이 됐다      flushInterval 이 지났다        → 크래시 유실이 이 간격에 묶인다
 * 커졌다          flushBytes 에 닿았다           → 오브젝트 하나가 너무 크지 않다
 * 소리가 끊겼다    captureSamples 가 뛰었다        → 오브젝트가 공백을 안 품는다
 * ```
 *
 * 둘째가 없으면 오브젝트 하나에 「10초 소리 + 20초 공백 + 10초 소리」가 들어가고, 그러면
 * `bytes ÷ 2` 가 그 오브젝트의 길이라는 전제가 깨진다. 공백 유도가 통째로 그 전제 위에 있다.
 */
class SessionAudioBuffer(private val flushBytes: Long, private val flushInterval: Duration) {
    /** 낼 준비가 된 오브젝트 하나. 바이트는 이미 이어 붙었다. */
    data class PendingObject(
        val captureStartSamples: Long,
        val firstChunkSeq: Int,
        val lastChunkSeq: Int,
        val audio: ByteArray,
    ) {
        // ByteArray 를 든 data class 라 equals/hashCode 를 손으로 맞춘다. 기본 구현은 참조
        // 비교라 「같은 바이트인데 다르다」가 되고, 재시도 판정에서 그것이 조용히 틀린다.
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is PendingObject) return false
            return captureStartSamples == other.captureStartSamples &&
                firstChunkSeq == other.firstChunkSeq &&
                lastChunkSeq == other.lastChunkSeq &&
                audio.contentEquals(other.audio)
        }

        override fun hashCode(): Int {
            var result = captureStartSamples.hashCode()
            result = 31 * result + firstChunkSeq
            result = 31 * result + lastChunkSeq
            result = 31 * result + audio.contentHashCode()
            return result
        }
    }

    data class AppendResult(
        /** 지금 올려야 하는 오브젝트. 없으면 아직 모으는 중이다. */
        val ready: PendingObject?,
    )

    private class Chunk(val chunkSeq: Int, val captureSamples: Long, val audio: ByteArray)

    private val chunks = ArrayDeque<Chunk>()
    private var pendingBytes = 0L
    private var openedAt: Instant? = null

    val isEmpty: Boolean get() = chunks.isEmpty()

    fun append(chunkSeq: Int, captureSamples: Long, audio: ByteArray, now: Instant): AppendResult {
        require(audio.isNotEmpty()) { "빈 조각은 버퍼에 넣지 않습니다." }

        // 캡처가 끊겼으면 **이 조각을 넣기 전에** 자른다. 넣고 자르면 공백이 오브젝트 안에 들어간다.
        // 한 샘플도 봐주지 않는다 — 브라우저는 좌표를 정확히 나르므로 어긋남은 곧 빈 소리이고, 합본이 그만큼 당긴다
        // 번호가 건너뛰어도 자른다. 오브젝트의 [first..last] 가 그 사이 번호를 전부 담는다는 것을 ACK 가 믿는다
        val jumped = chunks.isNotEmpty() &&
            (captureSamples != expectedNextCaptureSamples() || chunkSeq != chunks.last().chunkSeq + 1)
        if (jumped) {
            val ready = take()
            open(chunkSeq, captureSamples, audio, now)
            return AppendResult(ready)
        }

        if (chunks.isEmpty()) {
            open(chunkSeq, captureSamples, audio, now)
        } else {
            chunks.addLast(Chunk(chunkSeq, captureSamples, audio))
            pendingBytes += audio.size
        }

        val due = pendingBytes >= flushBytes || Duration.between(requireNotNull(openedAt), now) >= flushInterval
        return AppendResult(if (due) take() else null)
    }

    /** 조각이 안 와도 간격이 지났으면 낸다. 넣을 때만 보면 조각이 끊긴 뒤의 마지막 몇 초가 영영 안 나간다. */
    fun takeIfDue(now: Instant): PendingObject? {
        val opened = openedAt ?: return null
        return if (Duration.between(opened, now) >= flushInterval) take() else null
    }

    /** 남은 것을 강제로 낸다. 종료·중단 경로가 쓴다. 없으면 `null`. */
    fun drain(): PendingObject? = if (chunks.isEmpty()) null else take()

    /**
     * 다음 조각이 이어진다면 있어야 할 캡처 위치. 마지막 조각의 시작 + 그 조각의 샘플 수다.
     *
     * **바이트에서 센다** — 조각이 몇 샘플인지는 길이가 말해 준다.
     */
    private fun expectedNextCaptureSamples(): Long {
        val last = chunks.last()
        return last.captureSamples + MeetingAxis.samplesOf(last.audio.size.toLong())
    }

    private fun open(chunkSeq: Int, captureSamples: Long, audio: ByteArray, now: Instant) {
        chunks.addLast(Chunk(chunkSeq, captureSamples, audio))
        pendingBytes = audio.size.toLong()
        openedAt = now
    }

    private fun take(): PendingObject {
        val first = chunks.first()
        val last = chunks.last()
        val audio = ByteArray(pendingBytes.toInt())
        var offset = 0
        for (chunk in chunks) {
            chunk.audio.copyInto(audio, offset)
            offset += chunk.audio.size
        }
        chunks.clear()
        pendingBytes = 0
        openedAt = null
        return PendingObject(first.captureSamples, first.chunkSeq, last.chunkSeq, audio)
    }
}
