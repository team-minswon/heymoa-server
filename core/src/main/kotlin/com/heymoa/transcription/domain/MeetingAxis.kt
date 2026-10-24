package com.heymoa.transcription.domain

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import java.time.Duration
import java.time.Instant

/**
 * 시간축이 둘이다.
 *
 * ```
 * 오디오 축   세션마다 0부터. 정수 샘플. 소리가 있는 샘플만
 * 회의 축     사람이 읽는 시각. 중지는 빠지고 캡처 공백은 남는다
 * ```
 *
 * 변환은 정수 샘플로 한다. 각 단계에서 ms 로 반올림하면 세션마다 오차가 쌓인다 —
 * 마지막 한 번만 내림한다.
 */
object MeetingAxis {
    /**
     * 세션 안의 캡처 샘플 `s` 를 회의 축 ms 로 옮긴다.
     *
     * `s` 가 오디오 샘플이 아니라 캡처 샘플이다. 캡처 공백이 회의 축에 남아 있으므로
     * 오디오 샘플을 그대로 옮기면 공백 뒤가 전부 당겨진다.
     */
    fun toMeetingMs(captureSamples: Long, sampleRate: Int, noteOffsetMs: Long): Long {
        require(captureSamples >= 0) { "캡처 샘플은 음수일 수 없습니다." }
        require(sampleRate > 0) { "샘플레이트는 양수여야 합니다." }
        require(noteOffsetMs >= 0) { "회의 축 원점은 음수일 수 없습니다." }
        return noteOffsetMs + Math.floorDiv(captureSamples * 1_000L, sampleRate.toLong())
    }

    /**
     * 끝난 세션이 회의 축에서 차지하는 길이. 다음 세션의 원점이 이 값들의 합이다.
     *
     * 봉인된 캡처 길이가 정본이다. 벽시계에는 연결 전후의 틈이 들어가서 그만큼 다음 세션이 소리 없이 밀린다.
     * 봉인 전이거나 `0` 으로 정산된 세션만 벽시계로 떨어진다.
     *
     * 끊겨 버려진 세션은 [abandonedUntil] 까지다. 소리가 끊긴 뒤 리스가 식을 때까지는 녹음 중이어야
     * 했던 시간이다 — 빼면 [다시 녹음]한 새 세션이 그만큼 당겨져 끊긴 시간이 축에서도 화면에서도 사라진다.
     * 그 몫은 `AudioGaps` 가 UPLOAD 공백으로 그린다.
     *
     */
    fun sessionLengthMs(
        startedAt: Instant,
        endedAt: Instant,
        captureSpanSamples: Long?,
        sampleRate: Int?,
        abandonedUntil: Instant? = null,
    ): Long {
        val captured = if (captureSpanSamples != null && captureSpanSamples > 0) {
            Math.floorDiv(captureSpanSamples * 1_000L, (sampleRate ?: CaptureContract.SAMPLE_RATE).toLong())
        } else {
            Duration.between(startedAt, endedAt).toMillis().coerceAtLeast(0)
        }
        abandonedUntil ?: return captured
        return maxOf(captured, Duration.between(startedAt, abandonedUntil).toMillis())
    }

    /** 회의 축 위의 세션 하나. 시작한 세션만 만든다 — 시작 안 한 세션은 축에 자리가 없다. */
    data class SessionSpan(
        val noteOffsetMs: Long,
        val startedAt: Instant,
        val endedAt: Instant?,
        val captureSpanSamples: Long?,
        val sampleRate: Int?,
        val endReason: TranscriptionSessionEndReason?,
        val leaseUntil: Instant?,
    ) {
        /** 이 세션이 회의 축에서 끝난 자리. 열려 있으면 [now] 까지, [now] 가 없으면 원점에 선다. */
        fun endMs(now: Instant?): Long {
            val ended = endedAt
                ?: return noteOffsetMs + (now?.let { Duration.between(startedAt, it).toMillis().coerceAtLeast(0) } ?: 0)
            return noteOffsetMs +
                sessionLengthMs(
                    startedAt,
                    ended,
                    captureSpanSamples,
                    sampleRate,
                    abandonedUntil(endReason, ended, leaseUntil),
                )
        }
    }

    /**
     * 회의 길이 — 회의 축의 끝. 전사의 `durationMs`, 노트의 `recordedDurationMs`, 다음 세션의 원점이 모두 이 값이다.
     *
     * 세션들이 끝난 자리 중 가장 늦은 곳이다. 정렬상 마지막 세션을 쓰면 시작 안 한 세션(`started_at` 이 NULL 이라 뒤로 간다)이
     * 골라져 0 이 된다. 길이 합을 쓰면 원점이 길이 합과 어긋난 옛 세션 뒤로 축이 짧아진다.
     *
     * [now] 가 있으면 열린 세션은 지금까지, 없으면 원점까지다 — 화면이 `activeSessionStartedAt` 부터 시계를 잰다.
     */
    fun lengthMs(spans: Iterable<SessionSpan>, now: Instant? = null): Long = spans.maxOfOrNull { it.endMs(now) } ?: 0

    /**
     * 워치독(또는 같은 탭의 새 시작)이 닫은 세션이 회의 축에서 끝나는 실제 시각. 종료와 리스 끝 중 이른 쪽이다 —
     * 워치독은 리스가 식은 뒤 `abandonAfter` 를 더 기다리는데, 그동안은 브라우저도 이미 녹음을 멈췄다.
     * 사람이 멈췄거나 다른 사유로 닫혔으면 null.
     */
    fun abandonedUntil(endReason: TranscriptionSessionEndReason?, endedAt: Instant?, leaseUntil: Instant?): Instant? {
        if (endReason != TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT || endedAt == null) return null
        return leaseUntil?.let { minOf(it, endedAt) } ?: endedAt
    }

    /** 컨테이너 없는 PCM16 이라 파싱 없이 바이트 ÷ 2 가 샘플 수다. */
    fun samplesOf(bytes: Long): Long {
        require(bytes >= 0) { "바이트 수는 음수일 수 없습니다." }
        require(bytes % 2 == 0L) { "PCM16 은 짝수 바이트여야 합니다 — 홀수는 잘린 샘플입니다." }
        return bytes / 2
    }

    /** 캡처 계약의 샘플 수를 길이(ms)로. */
    fun msOf(samples: Long): Long = samples * 1_000 / CaptureContract.SAMPLE_RATE
}
