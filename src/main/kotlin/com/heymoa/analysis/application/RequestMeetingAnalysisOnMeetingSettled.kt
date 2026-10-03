package com.heymoa.analysis.application

import com.heymoa.analysis.infra.AnalysisDispatchExecutorConfig.Companion.ANALYSIS_DISPATCH_EXECUTOR
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.common.domain.BaseException
import com.heymoa.diarization.application.event.DiarizationCompletedEvent
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunCompletedEvent
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 회의 뒤 분석의 계기입니다. 회의 종료·화자 분리 완료·전사 반영 완료의 커밋 뒤에 요청을 시도하고, 요청할지는
 * [RequestMeetingAnalysisHandler.request] 가 원본을 보고 정합니다. 원본 전체를 읽어 본문을 굳히는 일을 이벤트를 낸
 * 스레드가 기다리지 않게 분석 전송 executor 로 넘깁니다.
 */
@Component
class RequestMeetingAnalysisOnMeetingSettled(
    private val handler: RequestMeetingAnalysisHandler,
    private val notes: NoteRepository,
    private val properties: AnalysisProperties,
    @Qualifier(ANALYSIS_DISPATCH_EXECUTOR) private val executor: TaskExecutor,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onMeetingEnded(event: NoteMeetingEndedEvent) = submit(event.noteId)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onAudioSealed(event: NoteAudioSealedAfterMeetingEndEvent) = submit(event.noteId)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onDiarizationCompleted(event: DiarizationCompletedEvent) = submit(event.noteId)

    /** 반영은 회의 중에도 계속 끝나므로 회의가 끝난 노트만 넘겨 executor 대기열을 채우지 않습니다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onRunCompleted(event: TranscriptAnalysisRunCompletedEvent) {
        if (notes.findById(event.noteId)?.meetingStatus == MeetingStatus.ENDED) submit(event.noteId)
    }

    private fun submit(noteId: String) {
        if (!properties.autoRequest) return
        try {
            executor.execute { request(noteId) }
        } catch (error: TaskRejectedException) {
            log.warn("회의 분석 요청 전달 거절: noteId={}, exception={}", noteId, error.javaClass.simpleName)
        }
    }

    /** executor 스레드에서 난 예외는 기본 핸들러가 stderr 로만 찍어 로그 수집에 남지 않으므로 여기서 남깁니다. */
    private fun request(noteId: String) {
        try {
            handler.request(noteId)
        } catch (error: BaseException) {
            log.warn("회의 분석 자동 요청 거절: noteId={}, exception={}", noteId, error.javaClass.simpleName)
        } catch (error: RuntimeException) {
            log.error("회의 분석 자동 요청 실패: noteId={}", noteId, error)
        }
    }
}
