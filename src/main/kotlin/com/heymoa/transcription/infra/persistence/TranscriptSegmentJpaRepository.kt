package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.domain.TranscriptSegment
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface TranscriptSegmentJpaRepository : JpaRepository<TranscriptSegment, String> {
    /** `sequence` 의 범위가 세션 내 → 노트 내로 바뀌었다. */
    @Query("select coalesce(max(g.sequence), 0) from TranscriptSegment g where g.noteId = :noteId")
    fun maxSequence(noteId: String): Long

    @Query("select max(g.endedAtMs) from TranscriptSegment g where g.transcriptionSessionId = :transcriptionSessionId")
    fun maxEndedAtMs(transcriptionSessionId: String): Long?

    fun findFirstByTranscriptionSessionIdOrderByEndedAtMsDesc(transcriptionSessionId: String): TranscriptSegment?

    fun findFirstByTranscriptionSessionIdAndEndedAtMsLessThanEqualOrderByEndedAtMsDesc(
        transcriptionSessionId: String,
        endedAtMs: Long,
    ): TranscriptSegment?

    @Query(
        "select g from TranscriptSegment g where g.noteId = :noteId " +
            "and g.transcriptionSessionId = :transcriptionSessionId " +
            "and g.startedAtMs <= :toMs and g.endedAtMs > :fromMs",
    )
    fun findOverlapping(
        noteId: String,
        transcriptionSessionId: String,
        fromMs: Long,
        toMs: Long,
    ): List<TranscriptSegment>

    fun findAllByNoteIdOrderByStartedAtMs(noteId: String): List<TranscriptSegment>

    fun findByNoteIdAndId(noteId: String, id: String): TranscriptSegment?

    /**
     * 발화 하나를 **잠그고** 읽는다. 발화 단위 화자 지정이 쓴다.
     *
     * 그 경로는 「지정이 있나 보고, 없으면 만든다」인데 둘 사이가 안 막혀 있으면 같은 발화에
     * 동시에 온 두 요청이 **둘 다 없다고 읽고 둘 다 INSERT** 한다. `uk_..._segment` 가 뒤를
     * 막아 주지만 그건 500 이라, 더블 클릭이나 재시도만으로도 멱등해야 할 PUT 이 실패한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TranscriptSegment s where s.noteId = :noteId and s.id = :id")
    fun findByNoteIdAndIdForUpdate(noteId: String, id: String): TranscriptSegment?
}
