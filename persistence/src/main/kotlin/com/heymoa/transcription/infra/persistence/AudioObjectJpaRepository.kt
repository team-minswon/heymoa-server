package com.heymoa.transcription.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface AudioObjectJpaRepository : JpaRepository<AudioObjectEntity, String> {
    fun findFirstByTranscriptionSessionIdOrderByFirstChunkSeqAsc(transcriptionSessionId: String): AudioObjectEntity?

    fun findAllByTranscriptionSessionIdOrderByCaptureStartSamplesAsc(
        transcriptionSessionId: String,
    ): List<AudioObjectEntity>

    /**
     * 세션 순서 → 세션 안의 캡처 순서. 노트 하나의 오브젝트를 회의 축 순서로 세운다.
     *
     * `transcription_sessions` 를 조인해 `started_at` 으로 세션을 세운다 — 세션 id 는 TSID 라
     * 시간순이지만 그것에 기대면 id 생성 방식이 바뀔 때 조용히 틀린다.
     */
    @Query(
        "select o from AudioObjectEntity o, TranscriptionSessionEntity s " +
            "where o.transcriptionSessionId = s.id and s.noteId = :noteId " +
            "order by s.startedAt asc, o.captureStartSamples asc",
    )
    fun findAllByNoteIdOrderByCapture(noteId: String): List<AudioObjectEntity>

    @Query(
        "select count(o) > 0 from AudioObjectEntity o, TranscriptionSessionEntity s " +
            "where o.transcriptionSessionId = s.id and s.noteId = :noteId",
    )
    fun existsByNoteId(noteId: String): Boolean
}
