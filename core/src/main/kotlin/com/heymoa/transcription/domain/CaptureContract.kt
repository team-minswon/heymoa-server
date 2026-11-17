package com.heymoa.transcription.domain

/** 브라우저와 합의한 값입니다. 바꾸려면 `asyncapi.yml` 과 heymoa-web 의 `lib/transcription/capture-config.ts` 를 같이 고칩니다. */
object CaptureContract {
    const val SAMPLE_RATE = 16_000
    const val CHANNEL_COUNT = 1

    const val BYTES_PER_SAMPLE = 2

    const val MAX_FRAME_BYTES = 32_000
}
