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
     * 봉인된 캡처 길이가 정본이다. 벽시계에는 연결 전후의 틈과, 서버가 죽은 뒤 워치독이 닫기까지의
     * 죽은 시간이 들어가서 그만큼 다음 세션이 소리 없이 밀린다. 봉인 전이거나 `0` 으로 정산된
     * 세션만 벽시계로 떨어진다.
     *
     * `TranscriptionSessionJpaRepository.sumEndedDurationMs` 의 SQL 이 **같은 규칙**이다.
     */
    fun sessionLengthMs(startedAt: Instant, endedAt: Instant, captureSpanSamples: Long?, sampleRate: Int?): Long {
        if (captureSpanSamples != null && captureSpanSamples > 0) {
            return Math.floorDiv(captureSpanSamples * 1_000L, (sampleRate ?: CaptureContract.SAMPLE_RATE).toLong())
        }
        return Duration.between(startedAt, endedAt).toMillis().coerceAtLeast(0)
    }

    /** 바이트가 곧 샘플이다. 컨테이너가 없어 파싱도 실측도 없다. */
    fun samplesOf(bytes: Long): Long {
        require(bytes >= 0) { "바이트 수는 음수일 수 없습니다." }
        require(bytes % 2 == 0L) { "PCM16 은 짝수 바이트여야 합니다 — 홀수는 잘린 샘플입니다." }
        return bytes / 2
    }
}
