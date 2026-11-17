package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.TranscriptSegment
import org.slf4j.LoggerFactory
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

    @Transactional
    operator fun invoke(command: PersistTranscriptSegmentCommand): TranscriptSegmentResult? {
        val (note, session) = sessionRepository.lockNoteThenSession(noteRepository, command.sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        when (
            val verdict = LateUtterancePolicy.judge(
                session,
                note.meetingStatus == MeetingStatus.ENDED,
                command.receivedAt,
                properties.watchdog.abandonAfter,
                properties.lateUtteranceGrace,
            )
        ) {
            LateUtteranceVerdict.Accept -> Unit

            LateUtteranceVerdict.AcceptInGrace -> log.info(
                "늦은 발화 저장 완료: sessionId={}, sessionStatus={}, closedAgoMs={}, " +
                    "receivedAfterCloseMs={}, startedAtMs={}",
                command.sessionId,
                session.status,
                Duration.between(session.endedAt, clock.instant()).toMillis(),
                Duration.between(session.endedAt, command.receivedAt).toMillis(),
                command.utterance.startedAtMs,
            )

            is LateUtteranceVerdict.Reject -> {
                log.atLevel(verdict.level).log(
                    "종료된 세션의 발화 거절: sessionId={}, sessionStatus={}, endReason={}, startedAtMs={}",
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
                "겹친 발화 토큰 제거 완료: sessionId={}, receivedTokenCount={}, keptTokenCount={}",
                command.sessionId,
                received.tokens.size,
                utterance?.tokens?.size ?: 0,
            )
        }
        if (utterance == null) return null
        val segment = TranscriptSegment.create(
            command.sessionId,
            session.noteId,
            segmentRepository.nextSequence(session.noteId),
            utterance.text,
            utterance.startedAtMs,
            utterance.endedAtMs,
            runCatching { objectMapper.writeValueAsString(utterance.tokensForStorage()) }.getOrNull(),
        )
        return TranscriptSegmentResult.from(segmentRepository.save(segment))
    }
}
