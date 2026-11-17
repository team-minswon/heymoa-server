package com.heymoa.transcription.domain

/** 업체의 `start_ms` 는 그 스트림이 받은 바이트로 센 시간이라, 이어지지 않는 조각마다 캡처 위치에 닻을 새로 내립니다. */
class StreamClock {
    private class Anchor(val streamSamples: Long, val captureSamples: Long)

    private val anchors = mutableListOf<Anchor>()
    private var sentSamples = 0L
    private var nextCaptureSamples = -1L

    fun sent(captureSamples: Long, samples: Long) {
        if (captureSamples != nextCaptureSamples) anchors += Anchor(sentSamples, captureSamples)
        sentSamples += samples
        nextCaptureSamples = captureSamples + samples
    }

    fun captureSamplesAt(streamMs: Long): Long? {
        val streamSamples = Math.floorDiv(streamMs * CaptureContract.SAMPLE_RATE, 1_000L)
        val anchor = anchors.lastOrNull { it.streamSamples <= streamSamples } ?: anchors.firstOrNull() ?: return null
        return anchor.captureSamples + (streamSamples - anchor.streamSamples)
    }
}
