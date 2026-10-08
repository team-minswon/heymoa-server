package com.heymoa.transcription.infra.persistence

import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.TranscriptionSessionRef
import com.heymoa.transcription.domain.TranscriptionSession
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class TranscriptionSessionRepositoryImpl(
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
) : TranscriptionSessionRepository {
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값만 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다.
     * 읽어 오는 행이 `findByIdForUpdate` 로 이미 잠겨 영속 컨텍스트에 있으면 그 인스턴스를 그대로 갱신한다.
     * 캡처 원점·핸드오버 열은 반영하지 않는다 — 조건부 UPDATE 만 쓴다.
     */
    override fun save(session: TranscriptionSession): TranscriptionSession {
        val entity = session.id
            ?.let { id -> requireNotNull(transcriptionSessionJpaRepository.findByIdOrNull(id)) { "세션이 없습니다: id=$id" } }
            ?.also { it.reflect(session) }
            ?: TranscriptionSessionEntity.from(session)
        return transcriptionSessionJpaRepository.save(entity).toDomain()
    }

    override fun findById(id: String): TranscriptionSession? =
        transcriptionSessionJpaRepository.findByIdOrNull(id)?.toDomain()

    override fun findByIdForUpdate(id: String): TranscriptionSession? =
        transcriptionSessionJpaRepository.findByIdForUpdate(id)?.toDomain()

    override fun findNoteIdById(id: String): String? = transcriptionSessionJpaRepository.findNoteIdById(id)

    override fun renewLease(id: String, epoch: Int, now: java.time.Instant, until: java.time.Instant): Boolean =
        transcriptionSessionJpaRepository.renewLease(id, epoch, now, until) > 0

    override fun isActive(id: String): Boolean = transcriptionSessionJpaRepository.isActive(id)

    override fun fixCaptureOrigin(id: String, captureOriginSamples: Long): Long? {
        transcriptionSessionJpaRepository.recordCaptureOriginIfAbsent(id, captureOriginSamples)
        return transcriptionSessionJpaRepository.findCaptureOriginSamples(id)
    }

    override fun openHandover(id: String, epoch: Int): Boolean =
        transcriptionSessionJpaRepository.openHandover(id, epoch) > 0

    override fun closeHandover(id: String, fromEpoch: Int, cutMs: Long, tail: String, atEnd: Boolean): Boolean =
        transcriptionSessionJpaRepository.closeHandover(id, fromEpoch, cutMs, tail, atEnd) > 0

    override fun recordHandoverHeard(id: String, fromEpoch: Int, epoch: Int, heardMs: Long) {
        transcriptionSessionJpaRepository.recordHandoverHeard(id, fromEpoch, epoch, heardMs)
    }

    override fun markHandoverAlive(id: String, fromEpoch: Int) {
        transcriptionSessionJpaRepository.markHandoverAlive(id, fromEpoch)
    }

    override fun findHandoverFromStalledMs(id: String, fromEpoch: Int): Long? =
        transcriptionSessionJpaRepository.findHandoverFromStalledMs(id, fromEpoch)

    override fun abandonHandover(id: String, fromEpoch: Int) {
        transcriptionSessionJpaRepository.abandonHandover(id, fromEpoch)
    }

    override fun acceptHandover(id: String, epoch: Int) {
        transcriptionSessionJpaRepository.acceptHandover(id, epoch)
    }

    override fun findOpenByNoteId(noteId: String): TranscriptionSession? =
        transcriptionSessionJpaRepository.findFirstByNoteIdAndStatusIn(
            noteId,
            OPEN_STATUSES,
        )?.toDomain()

    override fun findOpenByNoteIdForUpdate(noteId: String): TranscriptionSession? =
        transcriptionSessionJpaRepository.findFirstByNoteIdAndStatusInForUpdate(
            noteId,
            OPEN_STATUSES,
        )?.toDomain()

    override fun findActiveAbandoned(deadline: java.time.Instant): List<TranscriptionSessionRef> =
        transcriptionSessionJpaRepository.findActiveAbandoned(deadline)

    override fun hasUnsealedMeetingEndedSession(noteId: String): Boolean =
        transcriptionSessionJpaRepository.hasUnsealedMeetingEndedSession(noteId)

    override fun findUnsealedMeetingEndedBefore(deadline: java.time.Instant): List<TranscriptionSessionRef> =
        transcriptionSessionJpaRepository.findUnsealedMeetingEndedBefore(deadline)

    override fun findAllByNoteIdOrderByStartedAt(noteId: String): List<TranscriptionSession> =
        transcriptionSessionJpaRepository.findAllByNoteIdOrderByStartedAtAsc(noteId).map { it.toDomain() }

    override fun sumEndedDurationMs(noteId: String): Long = transcriptionSessionJpaRepository.sumEndedDurationMs(noteId)

    override fun findEarliestStartedAt(noteId: String): java.time.Instant? =
        transcriptionSessionJpaRepository.findEarliestStartedAt(noteId)

    override fun flush() = transcriptionSessionJpaRepository.flush()

    private companion object {
        val OPEN_STATUSES = listOf(TranscriptionSessionStatus.READY, TranscriptionSessionStatus.ACTIVE)
    }
}
