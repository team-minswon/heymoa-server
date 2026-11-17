package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizeApiRequest
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.DiarizationProperties
import com.heymoa.transcription.application.AudioIngestHandler
import com.heymoa.transcription.domain.CaptureContract
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClientResponseException
import java.time.Clock
import java.time.Duration

@Service
class AssembleDiarizationJobService(
    private val state: DiarizationJobStateHandler,
    private val audioIngest: AudioIngestHandler,
    private val planFactory: MergePlanFactory,
    private val source: MergedAudioSource,
    private val store: MergedAudioStore,
    private val encoder: MergedAudioEncoder,
    private val api: DiarizationProviderPort,
    private val properties: DiarizationProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(): Boolean {
        if (!properties.pyannote.enabled) return false
        val claimed = state.claim() ?: return false
        return withLogContext(LogContext.NOTE_ID to claimed.noteId) { assemble(claimed) }
    }

    private fun assemble(claimed: DiarizationJobStateHandler.Claimed): Boolean {
        try {
            process(claimed)
        } catch (failure: Throwable) {
            when (val kind = AssemblyFailure.classify(failure)) {
                is AssemblyFailure.CircuitOpen -> return deferUntilCircuitCloses(claimed, kind)

                AssemblyFailure.Interrupted -> return settleInterruption(claimed)

                AssemblyFailure.Other ->
                    if (failure is Error) {
                        throw failure
                    } else if (state.isDeletedWithNote(claimed.jobId)) {
                        discardMergedOfDeletedNote(claimed)
                    } else {
                        concludeFailed(claimed, failure)
                    }
            }
        }
        return true
    }

    private fun deferUntilCircuitCloses(
        claimed: DiarizationJobStateHandler.Claimed,
        kind: AssemblyFailure.CircuitOpen,
    ): Boolean {
        log.warn("화자 분리 제출 건너뜀: jobId={}, target={}, reason=circuit_open", claimed.jobId, kind.breakerName)
        state.requeue(claimed.jobId, claimed.owner)
        return false
    }

    private fun settleInterruption(claimed: DiarizationJobStateHandler.Claimed): Boolean {
        // 인터럽트 표시가 남으면 상태 기록이 커넥션을 기다리다 또 끊깁니다.
        Thread.interrupted()
        runCatching { state.settleInterruptedAssembly(claimed.jobId, claimed.owner, SUBMIT_INTERRUPTED_REASON) }
            .onSuccess { logInterrupted(claimed, it) }
            .onFailure { log.warn("화자 분리 잡 상태 기록 실패: jobId={}, reason=shutdown", claimed.jobId) }
        Thread.currentThread().interrupt()
        return false
    }

    private fun discardMergedOfDeletedNote(claimed: DiarizationJobStateHandler.Claimed) {
        log.info("화자 분리 조립 건너뜀: jobId={}, noteId={}, reason=note_deleted", claimed.jobId, claimed.noteId)
        discardMerged(claimed)
    }

    private fun concludeFailed(claimed: DiarizationJobStateHandler.Claimed, failure: Throwable) {
        logAssemblyFailure(claimed.jobId, failure)
        state.concludeFailed(
            claimed.jobId,
            failure.message ?: failure::class.simpleName,
            failureCode = "assembly_failed",
            owner = claimed.owner,
        )
    }

    private fun logAssemblyFailure(jobId: String, failure: Throwable) {
        if (failure is RestClientResponseException) {
            log.error(
                "화자 분리 조립 실패: jobId={}, exception={}, status={}",
                jobId,
                failure.javaClass.simpleName,
                failure.statusCode.value(),
            )
        } else {
            log.error("화자 분리 조립 실패: jobId={}", jobId, failure)
        }
    }

    private fun logInterrupted(claimed: DiarizationJobStateHandler.Claimed, result: DiarizationJob.Interruption?) {
        when (result) {
            DiarizationJob.Interruption.RELEASED ->
                log.warn("화자 분리 조립 중단: jobId={}, reason=shutdown_released", claimed.jobId)

            DiarizationJob.Interruption.FAILED ->
                log.error("업체 제출 도중 종료 신호로 끊겨 다시 내지 않고 실패로 마감합니다: jobId={}", claimed.jobId)

            DiarizationJob.Interruption.NOT_OWNER, null ->
                log.warn("화자 분리 조립 중단: jobId={}, owner={}, reason=shutdown_not_owner", claimed.jobId, claimed.owner)
        }
    }

    private fun process(claimed: DiarizationJobStateHandler.Claimed) {
        val key = prepareMergedAudio(claimed) ?: return
        val options = properties.pyannote.options.forMeeting(claimed.participantCount)
        val submittedAt = clock.instant()
        val request = DiarizeApiRequest(
            url = store.presignedGetUrl(key, PRESIGN_TTL),
            webhook = properties.pyannote.webhookUrl,
            options = options,
        )
        if (!beginSubmit(claimed, key)) return
        val response = api.diarize(request)
        if (!recordSubmission(claimed, key, response.jobId)) return
        log.info(
            "화자 분리 제출 완료: jobId={}, providerJobId={}, maxSpeakers={}, elapsedMs={}",
            claimed.jobId,
            response.jobId,
            options.maxSpeakers,
            Duration.between(submittedAt, clock.instant()).toMillis(),
        )
    }

    private fun prepareMergedAudio(claimed: DiarizationJobStateHandler.Claimed): String? {
        audioIngest.reconcileNote(claimed.noteId)
        val plan = planFactory.of(claimed.noteId)
        if (plan == null) {
            log.info("화자 분리 조립 건너뜀: jobId={}, reason=no_audio", claimed.jobId)
            state.concludeWithoutAudio(claimed.jobId, claimed.owner)
            return null
        }

        val samples = plan.expectedBytes / CaptureContract.BYTES_PER_SAMPLE
        val key = mergedKey(claimed.noteId, claimed.jobId)
        val assembledAt = clock.instant()

        encoder.encode(
            feed = { pcm -> MergedAudioAssembler(source, properties.assemblePrefetch).assemble(plan, pcm) },
            use = { flac -> store.upload(key, flac) },
        )
        if (!state.recordMerged(claimed.jobId, claimed.owner, key, samples)) {
            if (state.isDeletedWithNote(
                    claimed.jobId,
                )
            ) {
                skipSubmitOfDeletedNote(claimed, key)
            } else {
                skipSubmitAfterLeaseLost(claimed)
            }
            return null
        }
        log.info(
            "합본 준비 완료: jobId={}, key={}, samples={}, elapsedMs={}",
            claimed.jobId,
            key,
            samples,
            Duration.between(assembledAt, clock.instant()).toMillis(),
        )
        return key
    }

    private fun beginSubmit(claimed: DiarizationJobStateHandler.Claimed, key: String): Boolean {
        when (state.beginSubmit(claimed.jobId, claimed.owner)) {
            DiarizationJobStateHandler.SubmitStart.STARTED -> return true
            DiarizationJobStateHandler.SubmitStart.NOTE_DELETED -> skipSubmitOfDeletedNote(claimed, key)
            DiarizationJobStateHandler.SubmitStart.LEASE_LOST -> skipSubmitAfterLeaseLost(claimed)
        }
        return false
    }

    private fun recordSubmission(
        claimed: DiarizationJobStateHandler.Claimed,
        key: String,
        providerJobId: String,
    ): Boolean {
        if (state.recordSubmitted(claimed.jobId, claimed.owner, providerJobId)) return true
        if (state.isDeletedWithNote(claimed.jobId)) {
            store.delete(key)
            log.info(
                "화자 분리 제출 기록 건너뜀: jobId={}, noteId={}, providerJobId={}, reason=note_deleted",
                claimed.jobId,
                claimed.noteId,
                providerJobId,
            )
            return false
        }
        log.error(
            "화자 분리 제출 기록 실패: jobId={}, owner={}, providerJobId={}",
            claimed.jobId,
            claimed.owner,
            providerJobId,
        )
        return true
    }

    private fun skipSubmitOfDeletedNote(claimed: DiarizationJobStateHandler.Claimed, key: String) {
        store.delete(key)
        log.info("합본 삭제 완료: jobId={}, noteId={}, key={}, reason=note_deleted", claimed.jobId, claimed.noteId, key)
    }

    private fun skipSubmitAfterLeaseLost(claimed: DiarizationJobStateHandler.Claimed) {
        log.warn("화자 분리 제출 건너뜀: jobId={}, owner={}, reason=lease_lost", claimed.jobId, claimed.owner)
    }

    private fun discardMerged(claimed: DiarizationJobStateHandler.Claimed) {
        runCatching { store.delete(mergedKey(claimed.noteId, claimed.jobId)) }
            .onFailure {
                log.warn(
                    "합본 삭제 실패: jobId={}, noteId={}, exception={}",
                    claimed.jobId,
                    claimed.noteId,
                    it.javaClass.simpleName,
                )
            }
    }

    private fun mergedKey(noteId: String, jobId: String) = "notes/$noteId/merged/$jobId.flac"

    private companion object {
        const val SUBMIT_INTERRUPTED_REASON = "업체 제출 도중 종료 신호로 끊김"

        // 서명 URL 은 서명한 임시 자격증명과 함께 만료되므로 자격증명 수명보다 짧게 둡니다.
        val PRESIGN_TTL: Duration = Duration.ofHours(1)
    }
}
