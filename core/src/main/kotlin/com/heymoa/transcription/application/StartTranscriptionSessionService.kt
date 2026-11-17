package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.billing.application.RecordingUsageTarget
import com.heymoa.note.application.MeetingStarterHandler
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.PausedMeetingFollowupRepository
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.domain.AutoEndStatus
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.application.DbConstraint
import com.heymoa.shared.application.DbConstraint.Companion.violates
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.application.dto.StartedTranscriptionSession
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.application.exception.MeetingAutoEndedException
import com.heymoa.transcription.application.exception.RecorderDisconnectedException
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@Service
class StartTranscriptionSessionService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteRepository: NoteRepository,
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
    private val transcriptionProperties: TranscriptionProperties,
    private val eventPublisher: ApplicationEventPublisher,
    private val interruptHandler: InterruptOpenTranscriptionSessionHandler,
    private val openSessionCleanupHandler: OpenTranscriptionSessionCleanupHandler,
    private val transactionTemplate: TransactionTemplate,
    private val newWorkspaceMeetingStartAlert: NewWorkspaceMeetingStartAlert,
    private val userRepository: UserRepository,
    private val followups: PausedMeetingFollowupRepository,
    private val meetingStarter: MeetingStarterHandler,
    private val recordingUsage: RecordingUsagePort,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(command: StartTranscriptionSessionCommand): StartedTranscriptionSession {
        val workspaceId = noteAccessHandler.requireNoteWithProject(command.userId, command.noteId).project.workspaceId
        openSessionCleanupHandler.reconcileStreamlessSession(command.noteId, caller = "start")
        repeat(USAGE_PREPARE_ATTEMPTS) {
            val usageTarget = recordingUsage.prepare(workspaceId, clock.instant())
            transactionTemplate.execute { start(command, usageTarget) }?.let { return it }
            log.info(
                "전사 세션 시작 재시도: userId={}, noteId={}, attempt={}, reason=usage_period_changed",
                command.userId,
                command.noteId,
                it + 1,
            )
        }
        error("사용량 기간이 연달아 바뀌어 녹음을 시작하지 못했습니다: noteId=${command.noteId}")
    }

    private fun start(
        command: StartTranscriptionSessionCommand,
        usageTarget: RecordingUsageTarget?,
    ): StartedTranscriptionSession? {
        val note = noteAccessHandler.requireNoteMemberForUpdate(command.userId, command.noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) throw endedException(command.noteId)
        val now = clock.instant()
        if (usageTarget != null && !recordingUsage.isCurrent(usageTarget, now)) return null
        val meetingStarts = note.meetingStartedById == null
        val open = transcriptionSessionRepository.findOpenByNoteIdForUpdate(command.noteId)
        if (open != null) {
            when (
                val verdict = OpenSessionTakeover.judge(
                    open,
                    command.userId,
                    command.clientInstanceId,
                    now,
                    transcriptionProperties.watchdog.abandonAfter,
                )
            ) {
                OpenSessionVerdict.Reuse -> {
                    log.info(
                        "열린 전사 세션 재사용 완료: userId={}, noteId={}, sessionId={}, status={}",
                        command.userId,
                        command.noteId,
                        open.id,
                        open.status,
                    )
                    return StartedTranscriptionSession(TranscriptionSessionResult.from(open), created = false)
                }

                OpenSessionVerdict.RecorderDisconnected -> throw RecorderDisconnectedException()

                OpenSessionVerdict.AlreadyRecording -> throw ActiveTranscriptionSessionException()

                is OpenSessionVerdict.Interrupt -> {
                    val previousStatus = open.status
                    interruptHandler.interrupt(note, open, verdict.reason, now)
                    transcriptionSessionRepository.flush()
                    log.info(
                        "버려진 전사 세션 정리 완료: userId={}, noteId={}, sessionId={}, previousStatus={}, endReason={}, " +
                            "clientInstanceId={}, sameClient={}",
                        command.userId,
                        command.noteId,
                        open.id,
                        previousStatus,
                        verdict.reason,
                        command.clientInstanceId,
                        open.openedBy(command.clientInstanceId),
                    )
                }
            }
        }
        note.startMeetingBy(command.userId, if (meetingStarts) meetingStarter.languageOf(command.userId) else null)
        noteRepository.save(note)
        val session = TranscriptionSession.create(
            command.noteId,
            command.userId,
            now.plus(transcriptionProperties.readyTimeout),
        )
        val saved = try {
            transcriptionSessionRepository.save(session).also { transcriptionSessionRepository.flush() }
        } catch (e: DataIntegrityViolationException) {
            // flush 를 여기서 하는 이유는 INSERT 를 커밋까지 미루면 이 catch 가 열린 세션 유일 제약 위반을 못 잡기 때문입니다
            if (e.violates(DbConstraint.TRANSCRIPTION_SESSION_OPEN)) {
                throw ActiveTranscriptionSessionException(cause = e)
            }
            throw e
        }
        usageTarget?.let { recordingUsage.open(requireNotNull(saved.id), it) }
        val firstRecording = userRepository.markFirstRecording(command.userId, now)
        val result = TranscriptionSessionResult.from(saved)
        if (meetingStarts) {
            afterCommit { newWorkspaceMeetingStartAlert(command.userId, command.noteId, note.projectId) }
            eventPublisher.publishEvent(
                NoteMeetingStartedEvent(
                    command.noteId,
                    note.meetingStatus,
                    note.meetingStartedAt,
                    recordedDurationMs = 0,
                    activeSessionStartedAt = null,
                ),
            )
        }
        log.info(
            "전사 세션 생성 완료: userId={}, noteId={}, sessionId={}, readyExpiresAt={}, firstRecording={}",
            command.userId,
            command.noteId,
            result.sessionId,
            result.readyExpiresAt,
            firstRecording,
        )
        return StartedTranscriptionSession(result, created = true, firstRecording = firstRecording)
    }

    private fun endedException(noteId: String) =
        if (followups.findLatestByNoteId(noteId)?.autoEndStatus == AutoEndStatus.ENDED) {
            MeetingAutoEndedException()
        } else {
            MeetingAlreadyEndedException()
        }

    private companion object {
        const val USAGE_PREPARE_ATTEMPTS = 2
    }
}
