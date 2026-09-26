package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration

@Component
class PersistTranscriptSegmentHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val objectMapper: ObjectMapper,
    private val noteRepository: NoteRepository,
    private val properties: TranscriptionProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * **좌표를 안 더한다** (APP-417). 토큰이 시각을 들고 오고 스트림 원점이 거기 더해진 뒤라,
     * 여기서 `note_offset_ms` 를 또 더하면 두 번 더해진다.
     *
     * 부착이 바뀌는 동안 옛 부착과 새 부착이 같은 소리를 전사한다. 세션 잠금 안에서 먼저 저장된 발화와 겹친 말을
     * 빼므로 먼저 저장한 쪽이 이긴다. 다 겹치면 저장하지 않고 `null` 이다.
     */
    @Transactional
    operator fun invoke(command: PersistTranscriptSegmentCommand): TranscriptSegmentResult? {
        // 번호가 노트 안에서 매겨지고, 유예 안에 닫힌 세션의 늦은 발화는 새 세션과 같은 노트에 쓴다. 그래서 노트를 잠근다.
        // 순서는 `회의 → 세션` 이다. 엔티티를 먼저 실으면 잠근 뒤 재조회가 그 스냅샷을 돌려준다
        val noteId = sessionRepository.findNoteIdById(command.sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        val note = noteRepository.findByIdForUpdate(noteId) ?: throw TranscriptionSessionNotFoundException()
        val session = sessionRepository.findByIdForUpdate(command.sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (!session.acceptsLateUtterance()) {
            // 회의가 끝났으면 받은 시각과 상관없이 거절한다 — ai 가 경계를 본 뒤 행이 붙으면 안 된다 (D-10)
            if (note.meetingStatus != MeetingStatus.ENDED &&
                session.inLateUtteranceGrace(
                    command.receivedAt,
                    properties.watchdog.abandonAfter,
                    properties.lateUtteranceGrace,
                )
            ) {
                log.info(
                    "닫힌 지 유예 안인 세션의 늦은 발화를 저장합니다: sessionId={}, sessionStatus={}, closedAgoMs={}, " +
                        "receivedAfterCloseMs={}, startedAtMs={}",
                    command.sessionId,
                    session.status,
                    Duration.between(session.endedAt, clock.instant()).toMillis(),
                    Duration.between(session.endedAt, command.receivedAt).toMillis(),
                    command.utterance.startedAtMs,
                )
            } else {
                // 회의가 끝나 버리는 것은 D-10 이 의도한 결과라 WARN 이다(소리는 S3 에 남고 화면이 「못 올린 N초」로 알린다).
                // 세션이 회의 종료로 닫혔든, 유예 안에 닫혔는데 그새 회의가 끝났든 같다. 나머지는 사람이 봐야 할 유실이라 ERROR
                val level = if (session.endReason == TranscriptionSessionEndReason.MEETING_ENDED ||
                    note.meetingStatus == MeetingStatus.ENDED
                ) {
                    Level.WARN
                } else {
                    Level.ERROR
                }
                log.atLevel(level).log(
                    "종료된 세션에 온 발화를 버립니다: sessionId={}, sessionStatus={}, endReason={}, startedAtMs={}",
                    command.sessionId,
                    session.status,
                    session.endReason,
                    command.utterance.startedAtMs,
                )
                throw TranscriptionSessionNotActiveException()
            }
        }
        val received = command.utterance
        val covered = segmentRepository
            .findOverlapping(session.noteId, command.sessionId, received.startedAtMs, received.endedAtMs)
            .map { it.startedAtMs until it.endedAtMs }
        val utterance = received.outside(covered)
        if (utterance !== received) {
            log.info(
                "먼저 저장된 발화와 겹친 말을 뺍니다: sessionId={}, receivedTokens={}, keptTokens={}",
                command.sessionId,
                received.tokens.size,
                utterance?.tokens?.size ?: 0,
            )
        }
        if (utterance == null) return null
        val segment = TranscriptSegment.create(
            command.sessionId,
            session.noteId,
            // 번호도 노트 안에서 이어진다. 클라이언트가 준 세션 내 순서를 안 쓴다.
            segmentRepository.nextSequence(session.noteId),
            utterance.text,
            utterance.startedAtMs,
            utterance.endedAtMs,
            runCatching { objectMapper.writeValueAsString(utterance.tokens) }.getOrNull(),
        )
        return TranscriptSegmentResult.from(segmentRepository.save(segment))
    }
}
