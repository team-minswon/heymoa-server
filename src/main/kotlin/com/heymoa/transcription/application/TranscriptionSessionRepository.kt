package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptionSessionRef
import com.heymoa.transcription.domain.TranscriptionSession

interface TranscriptionSessionRepository {
    fun save(session: TranscriptionSession): TranscriptionSession

    fun findById(id: String): TranscriptionSession?

    fun findByIdForUpdate(id: String): TranscriptionSession?

    /** 잠그기 전에 노트 id 만 얻는다. 엔티티를 실으면 잠근 뒤 재조회가 그 스냅샷을 돌려준다. */
    fun findNoteIdById(id: String): String?

    /** 조각 도착 시각을 ACTIVE 세션에만 쓴다. 엔티티를 싣지 않으므로 닫힌 세션을 되살리지 못한다. */
    // 갱신된 행이 있으면 true. ACTIVE 인 행만 갱신하므로 false 는 「그 세션은 이미 닫혔다」다.
    fun touchChunk(id: String, now: java.time.Instant): Boolean

    /** 오디오를 업체로 보내기 직전에 확인한다. 조각 시각 UPDATE와 달리 이 조회는 눌러서 하지 않는다. */
    fun isActive(id: String): Boolean

    fun findOpenByNoteId(noteId: String): TranscriptionSession?

    fun findOpenByNoteIdForUpdate(noteId: String): TranscriptionSession?

    /** 조각이 [deadline] 이후로 안 온 ACTIVE 세션. 워치독이 읽는다. */
    fun findActiveStale(deadline: java.time.Instant): List<TranscriptionSessionRef>

    /** 회의 종료로 닫혔지만 스트림이 마지막 오디오 길이를 아직 확정하지 않은 세션. */
    fun hasUnsealedMeetingEndedSession(noteId: String): Boolean

    /** 스트림이 돌아오지 않아 정산 상한을 넘긴 세션. */
    fun findUnsealedMeetingEndedBefore(deadline: java.time.Instant): List<TranscriptionSessionRef>

    /** 회의 축 순서로. 세션 사이가 `PAUSE` 공백이고, 세션 안이 나머지 둘이다. */
    fun findAllByNoteIdOrderByStartedAt(noteId: String): List<TranscriptionSession>

    /** 이 노트에서 이미 끝난 세션들의 길이 합. 다음 세션의 회의 축 원점이다. */
    fun sumEndedDurationMs(noteId: String): Long

    /** 구 인스턴스가 롤링 중 활성화한 세션을 포함한 최초 시작 시각. */
    fun findEarliestStartedAt(noteId: String): java.time.Instant?

    fun flush()
}
