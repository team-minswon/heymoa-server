package com.heymoa.transcription.domain

/**
 * 브라우저와 합의한 값. 바꾸려면 `asyncapi.yml` 과 heymoa-web 의
 * `lib/transcription/capture-config.ts` 를 같이 고쳐야 한다.
 *
 * 실제로 열린 레이트는 기기마다 다를 수 있어 **세션 열에 저장**한다. 나중에 이 값을 바꿔도
 * 옛 세션의 좌표가 안 밀리는 이유가 그것이다.
 */
object CaptureContract {
    const val SAMPLE_RATE = 16_000
    const val CHANNEL_COUNT = 1

    /** PCM16 이라 샘플 하나가 2 byte 다. 바이트 ÷ 2 = 샘플 수. */
    const val BYTES_PER_SAMPLE = 2

    /** 샘플 하나. 홀수 byte 는 잘린 샘플이라 오류다. */
    const val MIN_FRAME_BYTES = BYTES_PER_SAMPLE

    /** 1초분. */
    const val MAX_FRAME_BYTES = 32_000
}
