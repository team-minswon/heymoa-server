package com.heymoa.transcription.application.dto

import com.heymoa.transcription.domain.UtteranceAccumulator
import java.time.Instant

/**
 * 발화 한 행을 저장하라.
 *
 * 좌표가 이미 회의 축이다. 스트림 원점이 더해진 뒤라 저장 쪽이 `note_offset_ms` 를 또 더하면 두 번 더해진다.
 *
 * [receivedAt] 은 업체에게서 발화를 받은 시각이다. 닫힌 세션의 유예는 이 시각으로 잰다.
 */
data class PersistTranscriptSegmentCommand(
    val sessionId: String,
    val utterance: UtteranceAccumulator.Utterance,
    val receivedAt: Instant,
)
