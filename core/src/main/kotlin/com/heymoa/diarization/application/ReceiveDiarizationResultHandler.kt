package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizationApiResult
import com.heymoa.diarization.application.event.DiarizationCompletedEvent
import com.heymoa.diarization.application.event.DiarizationFailedEvent
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.diarization.domain.SpeakerLabel
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.ProductEventName
import com.heymoa.transcription.domain.CaptureContract
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 업체 결과를 받아 turn 으로 남긴다 (APP-419). webhook 과 워치독이 **같은 문으로** 들어온다.
 *
 * **`provider_job_id` 가 멱등 키다.** 결과가 두 번 와도 turn 이 안 늘고, 그 사이에 사람이
 * 고친 화자 이름도 안 건드린다.
 *
 * **Service 가 아니라 Handler 다.** 들어오는 문이 둘이고 그중 하나가 워치독(Service)이라,
 * Service 로 두면 `Service → Service` 직접 호출이 된다 (rule `architecture`). 둘이 같이 부른다.
 */
@Component
class ReceiveDiarizationResultHandler(
    private val jobRepository: DiarizationJobRepository,
    private val noteRepository: NoteRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val planFactory: MergePlanFactory,
    private val mapSpeakers: MapSpeakersToSegmentsHandler,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    private val productEvent: RecordNoteProductEventHandler,
    private val recordingPurge: RecordingPurgeHandler,
    private val metrics: DiarizationMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun receive(result: DiarizationApiResult, raw: String, origin: String): Boolean {
        // **잠그는 순서는 `회의 → 잡` 이다.** 노트 삭제가 회의를 잠근 뒤 잡을 cascade 로 지우는데,
        // 여기서 잡을 먼저 잠그고 turn 을 넣으면(FK 가 회의 행을 잡는다) 둘이 서로 물린다.
        val job = jobRepository.findNoteIdByProviderJobId(result.jobId)
            ?.let { noteRepository.findByIdForUpdate(it) }
            ?.let { jobRepository.findByProviderJobIdForUpdate(result.jobId) }
            ?: run {
                // 우리가 모르는 잡이다. 200 으로 답해 재전송을 멈춘다 — 재시도해도 결과가 같다
                log.warn("화자 분리 결과 무시: providerJobId={}, reason=unknown_job", result.jobId)
                return false
            }
        // 콜백 줄은 jobId 만 적는다. 노트 타임라인에 묶이게 noteId 를 싣는다(APP-1362). 지우는 것은 부르는 쪽이다 —
        // webhook 은 요청 필터가, 워치독은 잡마다 감싼 withLogContext 가 되돌린다
        MDC.put(LogContext.NOTE_ID, job.noteId)
        // **두 번째 도착은 정상이다.** 업체가 재전송하고, 워치독과 webhook 이 겹칠 수도 있다
        if (job.isConcluded()) {
            log.info("화자 분리 결과 무시: providerJobId={}, jobId={}, reason=already_received", result.jobId, job.id)
            return true
        }
        if (!result.isTerminal()) return false
        // 상태만 받은 응답은 실제 빈 결과의 증거가 아닙니다. 워치독이 결과를 다시 조회합니다.
        val turns = result.output?.diarization
        if (result.succeeded() && turns == null) return false

        // 여기부터는 이 결과로 잡을 종결합니다. 중복·미완 도착은 위에서 걸렀습니다
        metrics.resultReceived(origin)
        if (!job.keepRawResult(raw, origin, clock.instant())) {
            log.warn("화자 분리 원문 저장 건너뜀: jobId={}, bytes={}, reason=too_large", job.id, raw.toByteArray().size)
        }

        if (!result.succeeded()) {
            // **화자가 없어도 확인 대기까지 간다.** 안 그러면 그 회의가 영영 멈춘다
            job.conclude(DiarizationOutcome.FAILED, "업체가 ${result.status} 로 끝냈습니다.")
            conclude(job)
            events.publishEvent(DiarizationFailedEvent(job.noteId))
            log.warn("화자 분리 실패: jobId={}, providerJobId={}, status={}", job.id, result.jobId, result.status)
            productEvent(
                ProductEventName.DIARIZATION_FAILED,
                job.noteId,
                properties = mapOf("reason" to "vendor_failed"),
            )
            return true
        }

        if (turns.isNullOrEmpty()) {
            val mapped = mapSpeakers.map(requireNotNull(job.id), job.noteId)
            job.completeMapping(mapped.segments, clock.instant())
            // 모델은 영속 컨텍스트에 붙어 있지 않다. 이벤트 앞에 저장한다(리스너는 커밋 뒤 이 행을 읽는다)
            conclude(job)
            events.publishEvent(DiarizationCompletedEvent(job.noteId))
            log.info("화자 분리 완료: jobId={}, turnCount=0", job.id)
            productEvent(ProductEventName.DIARIZATION_COMPLETED, job.noteId)
            return true
        }

        val plan = planFactory.of(job.noteId) ?: run {
            job.conclude(DiarizationOutcome.FAILED, "합본 계획을 다시 만들 수 없습니다.")
            conclude(job)
            events.publishEvent(DiarizationFailedEvent(job.noteId))
            log.error("결과를 받았는데 합본 계획이 없습니다: jobId={}, noteId={}", job.id, job.noteId)
            productEvent(
                ProductEventName.DIARIZATION_FAILED,
                job.noteId,
                properties = mapOf("reason" to "no_audio_plan"),
            )
            return true
        }

        var ignoredTurns = 0
        val saved = turnRepository.saveAll(
            turns.mapNotNull { turn ->
                // 업체가 합본 밖을 가리키면 그 turn 만 버린다. 하나 때문에 회의를 잃지 않는다
                runCatching {
                    DiarizationTurn.create(
                        diarizationJobId = requireNotNull(job.id),
                        noteId = job.noteId,
                        speakerLabel = SpeakerLabel.of(turn.speaker),
                        startedAtMs = plan.toMeetingMs(toSamples(turn.start)),
                        endedAtMs = plan.exclusiveEndToMeetingMs(
                            toSamples(turn.end).coerceAtLeast(toSamples(turn.start)),
                        ),
                    )
                }.onFailure { ignoredTurns++ }.getOrNull()
            },
        )
        // turn 마다 남기면 업체가 어긋난 결과를 줄 때 줄이 turn 수만큼 는다. 개수만 한 줄로 남긴다
        if (ignoredTurns > 0) log.warn("합본 밖을 가리키는 turn 무시: jobId={}, count={}", job.id, ignoredTurns)
        // **저장한 다음에 붙인다.** 매핑이 turn 을 다시 읽으므로 순서가 뒤바뀌면 0건이 나온다
        val mapped = mapSpeakers.map(requireNotNull(job.id), job.noteId)
        job.completeMapping(mapped.segments, clock.instant())
        conclude(job)
        events.publishEvent(DiarizationCompletedEvent(job.noteId))
        log.info(
            "화자 분리 완료: jobId={}, savedTurnCount={}, turnCount={}, mappedCount={}",
            job.id,
            saved.size,
            turns.size,
            mapped.mappedCount,
        )
        productEvent(ProductEventName.DIARIZATION_COMPLETED, job.noteId)
        return true
    }

    /** 종결한 잡을 저장하고 같은 트랜잭션에 녹음 삭제 의도를 쓴다(APP-1374). 결과를 받은 회의의 녹음은 더 쓸 데가 없다. */
    private fun conclude(job: DiarizationJob) {
        jobRepository.save(job)
        recordingPurge.concluded(job)
    }

    /** 업체는 초 단위 실수로 준다. */
    private fun toSamples(seconds: Double): Long = (seconds * CaptureContract.SAMPLE_RATE).toLong()
}
