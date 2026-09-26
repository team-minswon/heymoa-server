package com.heymoa.transcription.application.dto

import com.heymoa.transcription.domain.UtteranceAccumulator

/**
 * 발화 한 행을 저장하라 (APP-417).
 *
 * **좌표가 이미 회의 축이다.** 예전에는 세션 기준 값을 주고 저장 쪽이 `note_offset_ms` 를
 * 더했는데, 이제 토큰이 시각을 들고 오고 스트림 원점이 거기 더해진 뒤라 여기서 또 더하면
 * 두 번 더해진다.
 */
data class PersistTranscriptSegmentCommand(val sessionId: String, val utterance: UtteranceAccumulator.Utterance)
