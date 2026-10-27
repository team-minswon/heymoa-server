package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class TranscriptSegmentRepositoryImpl(private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository) :
    TranscriptSegmentRepository {
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 화자 라벨만 반영한다(`@DynamicUpdate` 라 UPDATE 도 그 열 하나다).
     * 반환값은 id 와 감사 시각이 채워진 모델이다. 같은 트랜잭션에서 이미 읽은 행이면 그 인스턴스를 그대로 갱신한다.
     */
    override fun save(segment: TranscriptSegment): TranscriptSegment {
        val entity = segment.id
            ?.let { id -> requireNotNull(transcriptSegmentJpaRepository.findByIdOrNull(id)) { "발화가 없습니다: id=$id" } }
            ?.also { it.reflect(segment) }
            ?: TranscriptSegmentEntity.from(segment)
        return transcriptSegmentJpaRepository.save(entity).toDomain()
    }

    override fun existsByIdAndNoteId(id: String, noteId: String): Boolean =
        transcriptSegmentJpaRepository.existsByIdAndNoteId(id, noteId)

    override fun nextSequence(noteId: String): Long = transcriptSegmentJpaRepository.maxSequence(noteId) + 1

    override fun maxEndedAtMs(transcriptionSessionId: String): Long? =
        transcriptSegmentJpaRepository.maxEndedAtMs(transcriptionSessionId)

    override fun findLatest(transcriptionSessionId: String, untilMs: Long?): TranscriptSegment? = if (untilMs == null) {
        transcriptSegmentJpaRepository.findFirstByTranscriptionSessionIdOrderByEndedAtMsDesc(transcriptionSessionId)
    } else {
        transcriptSegmentJpaRepository
            .findFirstByTranscriptionSessionIdAndEndedAtMsLessThanEqualOrderByEndedAtMsDesc(
                transcriptionSessionId,
                untilMs,
            )
    }?.toDomain()

    override fun findOverlapping(
        noteId: String,
        transcriptionSessionId: String,
        fromMs: Long,
        toMs: Long,
    ): List<TranscriptSegment> =
        transcriptSegmentJpaRepository.findOverlapping(noteId, transcriptionSessionId, fromMs, toMs).map {
            it.toDomain()
        }

    override fun findAllByNoteIdOrderByStartedAtMs(noteId: String): List<TranscriptSegment> =
        transcriptSegmentJpaRepository.findAllByNoteIdOrderByStartedAtMs(noteId).map { it.toDomain() }

    override fun findByNoteIdAndId(noteId: String, id: String): TranscriptSegment? =
        transcriptSegmentJpaRepository.findByNoteIdAndId(noteId, id)?.toDomain()

    override fun findAllByNoteIdAndIdIn(noteId: String, ids: Collection<String>): List<TranscriptSegment> =
        if (ids.isEmpty()) {
            emptyList()
        } else {
            transcriptSegmentJpaRepository.findAllByNoteIdAndIdIn(noteId, ids).map {
                it.toDomain()
            }
        }

    override fun findAllByNoteIdAndSequenceIn(noteId: String, sequences: Collection<Long>): List<TranscriptSegment> =
        if (sequences.isEmpty()) {
            emptyList()
        } else {
            transcriptSegmentJpaRepository.findAllByNoteIdAndSequenceIn(noteId, sequences).map { it.toDomain() }
        }

    override fun findByNoteIdAndIdForUpdate(noteId: String, id: String): TranscriptSegment? =
        transcriptSegmentJpaRepository.findByNoteIdAndIdForUpdate(noteId, id)?.toDomain()
}
