package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptSegment

interface TranscriptSegmentRepository {
    fun save(segment: TranscriptSegment): TranscriptSegment

    /** 그 발화가 이 노트의 것인가. 외부 에이전트가 넘긴 발화 ID 를 노트에 묶어 확인한다. */
    fun existsByIdAndNoteId(id: String, noteId: String): Boolean

    /** 노트 안에서 다음 순서. 세션이 바뀌어도 이어진다. */
    fun nextSequence(noteId: String): Long

    /** 이 세션에 저장된 발화의 끝 중 가장 늦은 것. 봉인 못 하고 죽은 세션의 길이를 되짚는다. */
    fun maxEndedAtMs(transcriptionSessionId: String): Long?

    /** 세션에서 [untilMs] 까지 끝난 발화 중 가장 늦게 끝난 것. [untilMs] 가 null 이면 전부에서. */
    fun findLatest(transcriptionSessionId: String, untilMs: Long?): TranscriptSegment?

    /** 이 세션에서 `[fromMs, toMs]` 와 겹치는 발화. */
    fun findOverlapping(
        noteId: String,
        transcriptionSessionId: String,
        fromMs: Long,
        toMs: Long,
    ): List<TranscriptSegment>

    /** 회의 축 순서로. 화자 매핑이 이 순서로 훑는다. */
    fun findAllByNoteIdOrderByStartedAtMs(noteId: String): List<TranscriptSegment>

    /**
     * 발화 하나. `noteId` 를 같이 받는 것이 신뢰 경계다 — 발화 id 는 식별자만 있으면
     * 보낼 수 있는 값이라, 남의 회의 발화에 이름을 붙이는 것을 여기서 막는다.
     */
    fun findByNoteIdAndId(noteId: String, id: String): TranscriptSegment?

    fun findAllByNoteIdAndIdIn(noteId: String, ids: Collection<String>): List<TranscriptSegment>

    /**
     * 노트 안의 순번으로 발화들. 회의 간 연결의 근거가 순번으로 오는데 외부 에이전트에게는 발화 ID·시각으로 넘긴다.
     * `noteId` 를 같이 받는 것은 [findAllByNoteIdAndIdIn] 과 같은 신뢰 경계다.
     */
    fun findAllByNoteIdAndSequenceIn(noteId: String, sequences: Collection<Long>): List<TranscriptSegment>

    /**
     * 발화 하나를 잠그고 읽는다. 발화 단위 화자 지정의 「보고 없으면 만든다」 구간을
     * 같은 발화끼리 직렬화한다 — 안 그러면 동시 요청 하나가 유니크 위반 500 으로 끝난다.
     */
    fun findByNoteIdAndIdForUpdate(noteId: String, id: String): TranscriptSegment?
}
