package com.heymoa.transcription.domain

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

    /** 바이트가 곧 샘플이다. 컨테이너가 없어 파싱도 실측도 없다. */
    fun samplesOf(bytes: Long): Long {
        require(bytes >= 0) { "바이트 수는 음수일 수 없습니다." }
        require(bytes % 2 == 0L) { "PCM16 은 짝수 바이트여야 합니다 — 홀수는 잘린 샘플입니다." }
        return bytes / 2
    }
}
