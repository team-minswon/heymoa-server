package com.heymoa.analysis.application

import com.heymoa.analysis.infra.AnalysisDispatchExecutorConfig.Companion.ANALYSIS_DISPATCH_EXECUTOR
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.event.DiarizationCompletedEvent
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 회의 뒤 분석의 계기입니다. 화자 분리 결과가 성공으로 저장되면, 화자 분리 잡이 없는 노트(pyannote 꺼짐·소리 없음)는 회의가 끝나면
 * 커밋 뒤에 분석을 요청합니다. heymoa-ai 왕복을 이벤트를 낸 스레드가 기다리지 않게 분석 전송 executor 로 넘깁니다.
 *
 * 회의 종료 쪽 화자 분리 잡은 같은 트랜잭션에서 만들어지므로(`CreateDiarizationJobOnMeetingEnd`) 커밋 뒤에 보면 있는지 알 수 있습니다.
 */
@Component
class RequestMeetingAnalysisOnMeetingSettled(
    private val handler: RequestMeetingAnalysisHandler,
    private val diarizations: DiarizationJobRepository,
    private val properties: AnalysisProperties,
    @Qualifier(ANALYSIS_DISPATCH_EXECUTOR) private val executor: TaskExecutor,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onDiarizationCompleted(event: DiarizationCompletedEvent) = submit(event.noteId)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onMeetingEnded(event: NoteMeetingEndedEvent) {
        if (properties.autoRequest && diarizations.findByNoteId(event.noteId) == null) submit(event.noteId)
    }

    private fun submit(noteId: String) {
        if (!properties.autoRequest) return
        try {
            executor.execute { handler.request(noteId) }
        } catch (error: TaskRejectedException) {
            log.warn("회의 분석 요청을 넘기지 못했습니다: noteId={}, reason={}", noteId, error.javaClass.simpleName)
        }
    }
}
