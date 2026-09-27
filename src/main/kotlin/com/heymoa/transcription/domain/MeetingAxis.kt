package com.heymoa.transcription.domain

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
 * 변환은 **정수 샘플**로 한다. 각 단계에서 ms 로 반올림하면 세션마다 오차가 쌓인다 —
 * 마지막 한 번만 내림한다.
 */
object MeetingAxis {
    /**
     * 세션 안의 캡처 샘플 `s` 를 회의 축 ms 로 옮긴다.
     *
     * `s` 가 **오디오 샘플이 아니라 캡처 샘플**이다. 캡처 공백이 회의 축에 남아 있으므로
     * 오디오 샘플을 그대로 옮기면 공백 뒤가 전부 당겨진다.
     */
    fun toMeetingMs(captureSamples: Long, sampleRate: Int, noteOffsetMs: Long): Long {
        require(captureSamples >= 0) { "캡처 샘플은 음수일 수 없습니다." }
        require(sampleRate > 0) { "샘플레이트는 양수여야 합니다." }
        require(noteOffsetMs >= 0) { "회의 축 원점은 음수일 수 없습니다." }
        return noteOffsetMs + Math.floorDiv(captureSamples * 1_000L, sampleRate.toLong())
    }

    /**
     * 역변환. 항상 내림이라 왕복하면 최대 한 샘플이 줄어든다 — 이 방향은 표시·탐색용이고
     * 저장 좌표의 정본은 항상 샘플 쪽이다.
     */
    fun toCaptureSamples(meetingMs: Long, sampleRate: Int, noteOffsetMs: Long): Long {
        require(sampleRate > 0) { "샘플레이트는 양수여야 합니다." }
        val relative = meetingMs - noteOffsetMs
        require(relative >= 0) { "회의 축 좌표가 세션 원점보다 앞설 수 없습니다." }
        return Math.floorDiv(relative * sampleRate.toLong(), 1_000L)
    }

    /**
     * 끝난 세션이 회의 축에서 차지하는 길이. **다음 세션의 원점이 이 값들의 합이다.**
     *
     * 봉인된 캡처 길이가 정본이다. 벽시계에는 연결 전후의 틈이 들어가서 그만큼 다음 세션이 소리 없이 밀린다.
     * 봉인 전이거나 `0` 으로 정산된 세션만 벽시계로 떨어진다.
     *
     * **끊겨 버려진 세션은 [abandonedUntil] 까지다** (D-25). 소리가 끊긴 뒤 리스가 식을 때까지는 녹음 중이어야
     * 했던 시간이다 — 빼면 [다시 녹음]한 새 세션이 그만큼 당겨져 끊긴 시간이 축에서도 화면에서도 사라진다.
     * 그 몫은 `AudioGaps` 가 UPLOAD 공백으로 그린다.
     *
     * `TranscriptionSessionJpaRepository.sumEndedDurationMs` 의 SQL 이 **같은 규칙**이다.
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

    /**
     * 워치독(또는 같은 탭의 새 시작)이 닫은 세션이 회의 축에서 끝나는 실제 시각. 종료와 리스 끝 중 이른 쪽이다 —
     * 워치독은 리스가 식은 뒤 `abandonAfter` 를 더 기다리는데, 그동안은 브라우저도 이미 녹음을 멈췄다.
     * 사람이 멈췄거나 다른 사유로 닫혔으면 null.
     */
    fun abandonedUntil(endReason: TranscriptionSessionEndReason?, endedAt: Instant?, leaseUntil: Instant?): Instant? {
        if (endReason != TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT || endedAt == null) return null
        return leaseUntil?.let { minOf(it, endedAt) } ?: endedAt
    }

    /** 바이트가 곧 샘플이다. 컨테이너가 없어 파싱도 실측도 없다. */
    fun samplesOf(bytes: Long): Long {
        require(bytes >= 0) { "바이트 수는 음수일 수 없습니다." }
        require(bytes % 2 == 0L) { "PCM16 은 짝수 바이트여야 합니다 — 홀수는 잘린 샘플입니다." }
        return bytes / 2
    }

    /** 캡처 계약의 샘플 수를 길이(ms)로. */
    fun msOf(samples: Long): Long = samples * 1_000 / CaptureContract.SAMPLE_RATE
}
