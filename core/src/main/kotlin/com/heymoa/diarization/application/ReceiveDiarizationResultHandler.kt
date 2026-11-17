package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizationApiResult
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.diarization.domain.SpeakerLabel
import com.heymoa.note.application.NoteRepository
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import com.heymoa.transcription.domain.CaptureContract
import org.slf4j.LoggerFactory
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
    private val clock: Clock,
    private val concludeJob: ConcludeDiarizationJobHandler,
    private val metrics: DiarizationMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun receive(result: DiarizationApiResult, raw: String, origin: String) {
        val job = lockNoteThenJob(result.jobId) ?: run {
            // 우리가 모르는 잡이다. 200 으로 답해 재전송을 멈춘다 — 재시도해도 결과가 같다
            log.warn("화자 분리 결과 무시: providerJobId={}, reason=unknown_job", result.jobId)
            return
        }
        withLogContext(LogContext.NOTE_ID to job.noteId) { apply(job, result, raw, origin) }
    }

    private fun lockNoteThenJob(providerJobId: String): DiarizationJob? =
        jobRepository.findNoteIdByProviderJobId(providerJobId)
            ?.let { noteRepository.findByIdForUpdate(it) }
            ?.let { jobRepository.findByProviderJobIdForUpdate(providerJobId) }

    private fun apply(job: DiarizationJob, result: DiarizationApiResult, raw: String, origin: String) {
        // **두 번째 도착은 정상이다.** 업체가 재전송하고, 워치독과 webhook 이 겹칠 수도 있다
        if (job.isConcluded()) {
            log.info("화자 분리 결과 무시: providerJobId={}, jobId={}, reason=already_received", result.jobId, job.id)
            return
        }
        if (!result.isTerminal()) return
        // 상태만 받은 응답은 실제 빈 결과의 증거가 아닙니다. 워치독이 결과를 다시 조회합니다.
        val turns = result.output?.diarization
        if (result.succeeded() && turns == null) return

        metrics.resultReceived(origin)
        if (!job.keepRawResult(raw, origin, clock.instant())) {
            log.warn("화자 분리 원문 저장 건너뜀: jobId={}, bytes={}, reason=too_large", job.id, raw.toByteArray().size)
        }

        if (!result.succeeded()) {
            concludeJob.fail(job, "업체가 ${result.status} 로 끝냈습니다.", productEventReason = "vendor_failed")
            log.warn("화자 분리 실패: jobId={}, providerJobId={}, status={}", job.id, result.jobId, result.status)
            return
        }

        if (turns.isNullOrEmpty()) {
            val mapped = mapSpeakers.map(requireNotNull(job.id), job.noteId, emptyList())
            concludeJob.complete(job, mapped.segments, clock.instant())
            log.info("화자 분리 완료: jobId={}, turnCount=0", job.id)
            return
        }

        val plan = planFactory.of(job.noteId) ?: run {
            concludeJob.fail(job, "합본 계획을 다시 만들 수 없습니다.", productEventReason = "no_audio_plan")
            log.error("결과를 받았는데 합본 계획이 없습니다: jobId={}, noteId={}", job.id, job.noteId)
            return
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
        val mapped = mapSpeakers.map(requireNotNull(job.id), job.noteId, saved)
        concludeJob.complete(job, mapped.segments, clock.instant())
        log.info(
            "화자 분리 완료: jobId={}, savedTurnCount={}, turnCount={}, mappedCount={}",
            job.id,
            saved.size,
            turns.size,
            mapped.mappedCount,
        )
    }

    /** 업체는 초 단위 실수로 준다. */
    private fun toSamples(seconds: Double): Long = (seconds * CaptureContract.SAMPLE_RATE).toLong()
}
