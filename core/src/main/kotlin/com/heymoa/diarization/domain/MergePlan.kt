package com.heymoa.diarization.domain

import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.MeetingAxis

/**
 * 합본이 어떤 모양이고, 그 안의 위치가 **회의 축 어디였는지** (APP-419). **순수하다.**
 *
 * 합본은 **소리가 있는 샘플만** 이어 붙인 것이다. 중지도 캡처 공백도 안 채운다 — 채우면
 * 파일이 커지고 업체 과금이 는다. 대신 되짚기가 두 단계가 된다.
 *
 * ```
 * 합본        소리가 있는 샘플만        ← 캡처 공백이 빠져 있다
 * 세션 캡처축  소리 + 그 사이의 공백     ← audio_samples ≤ capture_span_samples
 * 회의 축      note_offset_ms + 캡처축
 * ```
 *
 * **가운데 단계를 빼먹으면 공백이 있는 회의에서 화자가 통째로 밀린다.** 값이 있고
 * 그럴듯해서 아무도 못 알아챈다 — 그래서 변환을 **저장하는 쪽 한 곳**에만 둔다.
 *
 * 세션 오프셋은 앞선 세션들의 소리 샘플 누적합이라 **표를 안 만든다.** 그래서 조립이
 * 입력 행을 하나도 안 고치고, 재시도가 항상 같은 입력을 본다.
 */
class MergePlan private constructor(val parts: List<Part>) {
    /** 이 계획이 만들어야 할 바이트 수. **크기 검산의 기준이다.** */
    val expectedBytes: Long = parts.sumOf { it.audioSamples } * CaptureContract.BYTES_PER_SAMPLE

    private val totalSamples: Long = parts.sumOf { it.audioSamples }

    private val offsets: Map<String, Long> = buildMap {
        var acc = 0L
        for (part in parts) {
            put(part.transcriptionSessionId, acc)
            acc += part.audioSamples
        }
    }

    /** 합본에서 이 세션이 시작하는 샘플 위치. */
    fun offsetSamplesOf(transcriptionSessionId: String): Long =
        requireNotNull(offsets[transcriptionSessionId]) { "합본에 없는 세션입니다: $transcriptionSessionId" }

    /**
     * 합본의 샘플 위치가 **회의 축 몇 ms 였나.**
     *
     * **경계는 다음 것의 0번이다.** 길이 `n` 이 차지하는 자리는 `0..n-1` 이고 `n` 은 이미 다음이다.
     */
    fun toMeetingMs(mergedSamples: Long): Long {
        require(mergedSamples >= 0) { "합본 위치는 음수일 수 없습니다." }
        require(mergedSamples < totalSamples) { "합본 밖을 가리킵니다: $mergedSamples / $totalSamples" }

        var remaining = mergedSamples
        for (part in parts) {
            if (remaining < part.audioSamples) return part.toMeetingMs(remaining)
            remaining -= part.audioSamples
        }
        error("합본 위치를 세션으로 되짚지 못했습니다: $mergedSamples")
    }

    /**
     * **구간의 끝** 좌표를 되짚는다.
     *
     * 끝은 배타적이라 합본 길이와 같을 수 있는데 [toMeetingMs] 는 그것을 「밖」으로 본다.
     * 그대로 넣으면 **마지막 화자의 마지막 turn 이 통째로 버려진다** — 업체가 주는 마지막
     * 구간은 거의 항상 소리 끝에 닿는다.
     */
    fun toMeetingMsAtEnd(mergedSamples: Long): Long = toMeetingMs(mergedSamples.coerceAtMost(totalSamples - 1))

    /** 합본에 들어가는 세션 하나. */
    class Part(
        val transcriptionSessionId: String,
        /** 회의 축에서 이 세션이 시작한 자리. `transcription_sessions.note_offset_ms` 다. */
        val noteOffsetMs: Long,
        pieces: List<Piece>,
        /** 세션에 적힌 원점(`transcription_sessions.capture_origin_samples`). APP-693 전 세션은 null 이다. */
        captureOriginSamples: Long? = null,
    ) {
        /** **캡처 순서로 세운다.** 조회가 순서를 보장 안 해도 합본은 이 순서여야 한다. */
        val pieces: List<Piece> = pieces.sortedBy { it.captureStartSamples }

        val audioSamples: Long = pieces.sumOf { it.samples }

        /**
         * 세션의 캡처 원점. **0 이 아니다** — `currentFrame` 은 컨텍스트가 생긴 뒤로 계속 오른다. 적힌 값이 있으면 전사가
         * 쓴 그 값이다. 남은 첫 조각에서 다시 유도하면 첫 조각이 S3 에 안 남은 세션에서 화자가 그만큼 앞당겨진다.
         */
        private val captureOrigin: Long =
            captureOriginSamples ?: this.pieces.firstOrNull()?.captureStartSamples ?: 0

        /**
         * 이 세션 안의 소리 샘플 번호를 회의 축 ms 로.
         *
         * **조각을 걸어야 한다.** 조각 사이의 빈칸이 캡처 공백이고, 합본에는 그 빈칸이 없다.
         */
        fun toMeetingMs(sampleInPart: Long): Long {
            var remaining = sampleInPart
            for (piece in pieces) {
                if (remaining < piece.samples) {
                    // 원점보다 앞 소리는 전사도 세션 시작 자리에 붙인다
                    val capture = (piece.captureStartSamples + remaining - captureOrigin).coerceAtLeast(0)
                    return MeetingAxis.toMeetingMs(capture, CaptureContract.SAMPLE_RATE, noteOffsetMs)
                }
                remaining -= piece.samples
            }
            error("세션 안 위치를 조각으로 되짚지 못했습니다: $sampleInPart")
        }
    }

    /**
     * 합본에 들어가는 조각 하나. `audio_objects` 행 하나의 `[offsetSamples, offsetSamples + samples)` 다 —
     * 두 부착이 같은 조각을 올렸으면 행의 일부만 쓴다.
     */
    data class Piece(
        val s3Key: String,
        val captureStartSamples: Long,
        val samples: Long,
        val offsetSamples: Long = 0,
        /** 행이 말하는 오브젝트 전체 길이. S3 가 준 바이트를 이것과 대조한다. */
        val objectSamples: Long = samples,
    )

    companion object {
        /**
         * 소리가 **있는** 세션만 남긴다.
         *
         * 시작만 하고 조각이 안 온 세션에 자리를 주면 뒤의 오프셋이 전부 밀린다 —
         * 합본에는 애초에 그 세션의 바이트가 없다.
         */
        fun of(parts: List<Part>): MergePlan {
            val sounded = parts.filter { it.audioSamples > 0 }
            require(sounded.isNotEmpty()) { "조립할 소리가 없습니다." }
            return MergePlan(sounded)
        }
    }
}
