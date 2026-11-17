package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisRelationsFailedEvent
import com.heymoa.analysis.application.dto.MeetingAnalysisRequestCapturedEvent
import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.diarization.application.event.DiarizationCompletedEvent
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunCompletedEvent
import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.infra.ANALYSIS_DISPATCH_EXECUTOR
import com.heymoa.shared.infra.AnalysisProperties
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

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
    fun onDiarizationCompleted(event: DiarizationCompletedEvent) {
        submit(event.noteId)
        submit(event.noteId, handler::requestEnrichment)
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onCaptured(event: MeetingAnalysisRequestCapturedEvent) {
        if (event.stage == MeetingAnalysisStage.SUMMARY_FIRST) submit(event.noteId, handler::requestEnrichment)
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onRelationsFailed(event: MeetingAnalysisRelationsFailedEvent) = submit(event.noteId, handler::retryRelations)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onRunCompleted(event: TranscriptAnalysisRunCompletedEvent) {
        if (notes.findById(event.noteId)?.meetingStatus == MeetingStatus.ENDED) submit(event.noteId)
    }

    private fun submit(noteId: String, action: (String) -> String? = handler::request) {
        if (!properties.autoRequest) return
        try {
            executor.execute { request(noteId, action) }
        } catch (error: TaskRejectedException) {
            log.warn("회의 분석 요청 전달 거절: noteId={}, exception={}", noteId, error.javaClass.simpleName)
        }
    }

    /** executor 스레드에서 난 예외는 기본 핸들러가 stderr 로만 찍어 로그 수집에 남지 않으므로 여기서 남깁니다. */
    private fun request(noteId: String, action: (String) -> String?) {
        try {
            action(noteId)
        } catch (error: BaseException) {
            log.warn("회의 분석 자동 요청 거절: noteId={}, exception={}", noteId, error.javaClass.simpleName)
        } catch (error: RuntimeException) {
            log.error("회의 분석 자동 요청 실패: noteId={}", noteId, error)
        }
    }
}
