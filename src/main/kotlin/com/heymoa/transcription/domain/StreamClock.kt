package com.heymoa.transcription.domain

/**
 * 업체 스트림 하나의 시계를 캡처 좌표로 옮긴다.
 *
 * 업체의 `start_ms` 는 **그 스트림이 받은 바이트**로 센 시간이다. 보낸 조각이 캡처에서 이어져 있을 때만
 * 「첫 조각의 캡처 위치 + start_ms」가 캡처 위치다. 조각이 빠지면(브라우저 캡처 구멍, 따라잡기에서 버린
 * 앞부분) 업체 시계는 그 길이만큼 캡처보다 뒤처지고, 합본은 오브젝트마다 `capture_start_samples` 로
 * 되짚으므로 화자 라벨이 그만큼 다른 발화에 붙는다.
 *
 * 그래서 **이어지지 않는 조각마다 닻을 새로 내린다.** 합본이 오브젝트 경계에서 하는 것과 같은 셈이다.
 */
class StreamClock {
    private class Anchor(val streamSamples: Long, val captureSamples: Long)

    private val anchors = mutableListOf<Anchor>()
    private var sentSamples = 0L
    private var nextCaptureSamples = -1L

    /** 이 스트림에 조각 하나를 보냈다. 보낸 순서대로 부른다. */
    fun sent(captureSamples: Long, samples: Long) {
        if (captureSamples != nextCaptureSamples) anchors += Anchor(sentSamples, captureSamples)
        sentSamples += samples
        nextCaptureSamples = captureSamples + samples
    }

    /** 업체 시각(스트림 0 부터의 ms)이 캡처 어디였나. 아직 아무것도 안 보냈으면 `null`. */
    fun captureSamplesAt(streamMs: Long): Long? {
        val streamSamples = Math.floorDiv(streamMs * CaptureContract.SAMPLE_RATE, 1_000L)
        val anchor = anchors.lastOrNull { it.streamSamples <= streamSamples } ?: anchors.firstOrNull() ?: return null
        return anchor.captureSamples + (streamSamples - anchor.streamSamples)
    }
}
