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
        // 버려진 세션을 봉인하기 전에 S3 를 맞춘다. S3 호출이라 잠그는 트랜잭션 밖이고, 멤버가 아니면 부르지 않는다
        val workspaceId = noteAccessHandler.requireNoteWithProject(command.userId, command.noteId).project.workspaceId
        openSessionCleanupHandler.reconcileStreamlessSession(command.noteId, caller = "start")
        // 사용량 root·기간 행 준비는 workspace 잠금을 쓰므로 노트 잠금 전에 한다. 집행 대상이 아니면 null 이고 아무것도 안 바뀐다.
        // 노트 잠금을 기다리는 사이 고른 기간이 낡으면(PAID 만료·회수, 달 바뀜) 잠금을 풀고 준비부터 한 번 더 한다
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

    /** 사용량 기간이 잠금을 기다리는 사이 바뀌었으면 아무것도 쓰지 않고 null 이다. */
    private fun start(
        command: StartTranscriptionSessionCommand,
        usageTarget: RecordingUsageTarget?,
    ): StartedTranscriptionSession? {
        val note = noteAccessHandler.requireNoteMemberForUpdate(command.userId, command.noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) throw endedException(command.noteId)
        val now = clock.instant()
        if (usageTarget != null && !recordingUsage.isCurrent(usageTarget, now)) return null
        // 시작·재개를 시작자로 제한하지 않는다. 둘이 동시에 눌러도 노트 잠금과 열린 세션 유일 제약이
        // 둘째를 「이미 녹음 중」으로 막는다 — 그것이 사용자에게 사실인 말이다.
        val meetingStarts = note.meetingStartedById == null
        val open = transcriptionSessionRepository.findOpenByNoteIdForUpdate(command.noteId)
        // 남이 버린 세션은 여기서 걷는다. 워치독도 같은 판정으로 닫지만 주기가 있어서, 누가 바로 시작하면
        // 이 자리가 먼저 걷는다.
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
            // 같은 노트에 시작 둘이 동시에 오면 위의 조회가 둘 다 빈손일 수 있다. 둘째의 INSERT 가
            // 열린 세션 유일 제약에 걸린다 — 「이미 있다」이지 서버 고장이 아니다. flush 를 여기서
            // 하는 이유는 INSERT 를 커밋까지 미루면 이 catch 가 못 잡기 때문이다.
            if (e.violates(DbConstraint.TRANSCRIPTION_SESSION_OPEN)) {
                throw ActiveTranscriptionSessionException(cause = e)
            }
            throw e
        }
        // 새 세션만 사용 기록을 연다(재사용은 위에서 돌아갔다). 봉인된 사용이 제공량 이상이면 던져 세션 INSERT 도 롤백된다
        usageTarget?.let { recordingUsage.open(requireNotNull(saved.id), it) }
        // 새 세션을 만드는 이 한 경로만 「녹음 시작」이다 — 열린 세션 재사용(200)·재개도 새 세션이면 여기를 지나지만
        // 조건부 UPDATE 가 사용자당 정확히 한 번만 true 로 만든다. 노트 잠금 → 세션 → 사용자 행 순이고 같은 트랜잭션이라
        // 위 INSERT 가 롤백되면 표식도 롤백된다. 세션 생성이지 마이크 부착이 아니다: 생성 뒤 부착 전에 이탈해도 표식은 남는다
        val firstRecording = userRepository.markFirstRecording(command.userId, now)
        val result = TranscriptionSessionResult.from(saved)
        if (meetingStarts) {
            // 재개·재연결은 meetingStartedById 가 이미 있어 여기 안 온다. 커밋 뒤에 조회하므로 시작을 느리게 하지 않는다
            afterCommit { newWorkspaceMeetingStartAlert(command.userId, command.noteId, note.projectId) }
            // 아직 마이크가 안 붙었다 — `meetingStartedAt` 은 세션이 활성화될 때 찍힌다.
            // 그래서 이 이벤트의 시계 값은 전부 비어 있는 것이 사실이다.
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

    /**
     * 자동 종료된 회의는 따로 알린다 — 노트 응답의 자동 종료 정보와 같은 판정(가장 최근 중지의 후속 행이 `ENDED`)이다.
     * 종료된 회의는 다시 중지되지 않으므로 가장 최근 행이 곧 종료를 낸 행이다.
     */
    private fun endedException(noteId: String) =
        if (followups.findLatestByNoteId(noteId)?.autoEndStatus == AutoEndStatus.ENDED) {
            MeetingAutoEndedException()
        } else {
            MeetingAlreadyEndedException()
        }

    private companion object {
        /** 첫 준비 + 낡았을 때 한 번 더. 두 번 연달아 낡는 것은 잠금 대기 중 기간 경계가 두 번 지나야 한다. */
        const val USAGE_PREPARE_ATTEMPTS = 2
    }
}
