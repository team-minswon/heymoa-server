package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisRequestCapturedEvent
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisOutboxEvent
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.diarization.application.DiarizationViewQueryDao
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.MeetingAnalysisLifecycle
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 회의 분석 요청을 보관합니다. 요청은 매번 새 요청 ID 로 모든 영역을 담고 이전 실행을 재사용하지 않습니다.
 * 권한은 원본 읽기가 확인하고, JSON 의 모양은 infra Factory 만 압니다.
 *
 * 요청 행과 발행 이벤트를 같은 트랜잭션에 씁니다. 커밋되면 아웃박스가 큐로 보내고 ai 가 본문을 되받아 가므로,
 * 보관한 요청은 재배포에도 사라지지 않습니다.
 */
@Component
class CaptureMeetingAnalysisRequestHandler(
    private val reader: ReadMeetingAnalysisSourceHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val payloads: MeetingAnalysisPayloadPort,
    private val lifecycle: MeetingAnalysisLifecycle,
    private val notes: NoteRepository,
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val outbox: OutboxEventRepository,
    private val changed: PublishMeetingAnalysisChangedHandler,
    private val diarizations: DiarizationViewQueryDao,
    private val properties: AnalysisProperties,
    private val priorNotes: ReadPriorNotesHandler,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    private val projects: ProjectReader,
    private val input: CheckMeetingAnalysisInputHandler,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(userId: String, noteId: String, requestId: String): String {
        lockSource(noteId)
        return capture(userId, noteId, requestId, MeetingAnalysisStage.LEGACY)
    }

    private fun lockSource(noteId: String) {
        val note = notes.findById(noteId) ?: throw NoteNotFoundException()
        projects.findByIdForUpdate(note.projectId) ?: throw ProjectNotFoundException()
        notes.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
    }

    /**
     * 회의 종료, 녹음 봉인, 화자 분리 완료, 발화 반영 완료가 겹쳐 들어와도 자동 요청은 단계마다 노트당 한 번만 보관합니다.
     * 요청 B 는 판 2 요청 A 가 있고 요청 B 가 아직 없을 때만 보관합니다. 화자 분리 완료와 요청 A 보관 중 어느 쪽이 먼저
     * 커밋되더라도, 이 잠금 안에서 다시 확인하므로 한 번만 보관됩니다. 프로젝트 대비 재요청은 가장 최근 RELATIONS 가 다시 해 볼
     * 만하게 실패했고 노트당 상한을 넘지 않았을 때만 보관합니다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, propagation = Propagation.REQUIRES_NEW)
    fun automatic(userId: String, noteId: String, requestId: String, stage: MeetingAnalysisStage): Boolean {
        lockSource(noteId)
        val primary = requests.findLatestPrimaryByNoteId(noteId)
        val ready = when (stage) {
            MeetingAnalysisStage.ITEM_ENRICHMENT ->
                primary != null && !primary.legacy &&
                    requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.ITEM_ENRICHMENT)
                        ?.let { it.isNotOlderThan(primary) } != true

            MeetingAnalysisStage.RELATIONS_RETRY ->
                diarizations.jobStatus(noteId)?.outcome == DiarizationOutcome.SUCCEEDED &&
                    flow.relationsRetryable(noteId) &&
                    requests.countRelationsRetries(noteId) < properties.relationsRetryAttempts

            // 준비 판정을 이 잠금 안에서 다시 합니다. 밖에서 본 뒤 잠그기 전에 새 반영이 접수되면 도는 반영을 본문에 굳힙니다
            MeetingAnalysisStage.SUMMARY_FIRST -> primary == null && input.pending(noteId) == null

            else -> primary == null
        }
        if (!ready) return false
        val requestedStage = if (stage == MeetingAnalysisStage.ITEM_ENRICHMENT &&
            MeetingAnalysisRegion.RELATIONS in primary?.requestedRegions.orEmpty()
        ) {
            enrichmentStage(flow.flow(noteId))
        } else {
            stage
        }
        capture(userId, noteId, requestId, requestedStage)
        return true
    }

    /**
     * 두 재요청이 같은 이전 상태를 읽지 않도록 노트를 잠그고 READ_COMMITTED 에서 다시 판정합니다. 분석 실패이거나 요청 전이면
     * 요청 A 를 보냅니다. 검토 가능 상태에서 담당 영역이 실패했거나, 화자 분리가 끝났는데 요청 B 가
     * 없으면 요청 B 를 보냅니다. 관계가 이미 성공했으면 그 결과를 유지하고 담당만 다시 요청합니다.
     *
     * 요청 A 는 자동 요청과 같은 입력 준비 판정([CheckMeetingAnalysisInputHandler])을 지나야 합니다. 요청 전 상태는 흐름이 이미
     * 그 판정을 거쳤지만, 분석 실패 뒤에도 늦은 녹음이 봉인·반영 중일 수 있습니다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, propagation = Propagation.REQUIRES_NEW)
    fun retryable(userId: String, noteId: String, requestId: String): String {
        lockSource(noteId)
        return when (val decision = retryDecision(noteId, flow.flow(noteId))) {
            is RetryDecision.Accept -> capture(userId, noteId, requestId, decision.stage)
            is RetryDecision.Reject -> throw MeetingAnalysisRequestConflictException(decision.reason)
        }
    }

    /**
     * 지금 [current] 에서 수동 재요청을 받으면 어느 단계를 보낼지, 못 받으면 왜인지. [retryable] 과 흐름 조회의 `retryable` 이 이 판정
     * 하나를 씁니다 — 화면이 버튼을 내놓는 조건과 서버가 요청을 받는 조건이 갈리면 누를 때마다 409 가 나는 버튼이 생깁니다.
     * 읽기만 합니다. 보관 전 판정은 [retryable] 이 노트를 잠근 뒤 다시 부릅니다.
     */
    fun retryDecision(noteId: String, current: MeetingAnalysisFlow): RetryDecision = when {
        // 종료 뒤의 화자 분리 중은 입력이 준비 전이라는 뜻이라([FlowLadder]) 사유를 INPUT_NOT_READY 로 가릅니다
        current.status in RETRYABLE || (current.status == MeetingAnalysisFlowStatus.DIARIZING && ended(noteId)) ->
            when {
                input.pending(noteId) != null -> RetryDecision.Reject(MeetingAnalysisConflictReason.INPUT_NOT_READY)
                current.status !in RETRYABLE -> RetryDecision.Reject(MeetingAnalysisConflictReason.FLOW_NOT_RETRYABLE)
                else -> RetryDecision.Accept(MeetingAnalysisStage.SUMMARY_FIRST)
            }

        current.status == MeetingAnalysisFlowStatus.REVIEWABLE && enrichmentRetryable(noteId, current) ->
            RetryDecision.Accept(enrichmentStage(current))

        current.status == MeetingAnalysisFlowStatus.REVIEWABLE && flow.relationsRetryable(noteId) &&
            diarizations.jobStatus(noteId)?.outcome == DiarizationOutcome.SUCCEEDED ->
            RetryDecision.Accept(MeetingAnalysisStage.RELATIONS_RETRY)

        else -> RetryDecision.Reject(MeetingAnalysisConflictReason.FLOW_NOT_RETRYABLE)
    }

    sealed interface RetryDecision {
        data class Accept(val stage: MeetingAnalysisStage) : RetryDecision

        data class Reject(val reason: MeetingAnalysisConflictReason) : RetryDecision
    }

    private fun ended(noteId: String) = notes.findById(noteId)?.meetingStatus == MeetingStatus.ENDED

    /** 옛 요청 A 가 성공한 관계는 자동 B 와 담당 재시도 모두 대체하지 않습니다. */
    private fun enrichmentStage(current: MeetingAnalysisFlow): MeetingAnalysisStage {
        val relationsSucceeded = current.regions.any {
            it.region == MeetingAnalysisRegion.RELATIONS && it.state == MeetingAnalysisRegionState.SUCCEEDED
        }
        return if (relationsSucceeded) {
            MeetingAnalysisStage.ITEM_ENRICHMENT_RETRY
        } else {
            MeetingAnalysisStage.ITEM_ENRICHMENT
        }
    }

    private fun enrichmentRetryable(noteId: String, current: MeetingAnalysisFlow): Boolean {
        val state = current.regions.singleOrNull { it.region == MeetingAnalysisRegion.ITEM_ENRICHMENT }?.state
        val diarized = diarizations.jobStatus(noteId)?.outcome == DiarizationOutcome.SUCCEEDED
        val primary = requests.findLatestPrimaryByNoteId(noteId)
        val sent = requests.findLatestByNoteIdRequesting(noteId, MeetingAnalysisRegion.ITEM_ENRICHMENT)
            ?.let { primary != null && it.isNotOlderThan(primary) } == true
        // 옛 요청은 담당 영역을 요청 안에 함께 요청하므로 요청 B 를 따로 보내지 않습니다
        val twoPhase = primary?.legacy == false
        return twoPhase && diarized &&
            (state == MeetingAnalysisRegionState.FAILED || (state == MeetingAnalysisRegionState.PENDING && !sent))
    }

    private fun capture(userId: String, noteId: String, requestId: String, stage: MeetingAnalysisStage): String {
        // SUMMARY 의 안건 연결과 RELATIONS 의 명제 관계가 함께 이전 회의 입력을 사용합니다
        val prior = if (stage.schemaVersion != null &&
            stage.regions.any { it == MeetingAnalysisRegion.SUMMARY || it == MeetingAnalysisRegion.RELATIONS }
        ) {
            priorNotes.read(noteId)
        } else {
            emptyList()
        }
        val body = payloads.create(requestId, reader(userId, noteId), userId, stage, prior)
        requests.save(MeetingAnalysisRequest.create(requestId, noteId, userId, body, stage.regions))
        val now = clock.instant()
        // 본문(전사)은 싣지 않는다. 큐와 DLQ 에 남는 것은 식별자뿐이어야 한다
        outbox.save(
            OutboxEvent.of(
                eventType = MeetingAnalysisOutboxEvent.MEETING_ANALYSIS_REQUESTED.name,
                aggregateId = requestId,
                payload = mapOf("requestId" to requestId, "noteId" to noteId, "requestedAt" to now.toString()),
                now = now,
            ),
        )
        lifecycle.captured(requestId, noteId)
        changed(noteId)
        events.publishEvent(MeetingAnalysisRequestCapturedEvent(noteId, stage))
        return body
    }

    private companion object {
        val RETRYABLE = setOf(MeetingAnalysisFlowStatus.ANALYSIS_FAILED, MeetingAnalysisFlowStatus.NOT_REQUESTED)
    }
}
