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

/**
 * 잡 하나를 집어 조립하고 업체에 보낸다 (APP-419).
 *
 * **모든 외부 작업 전에 상태를 먼저 쓴다.** Spring graceful shutdown 이 20초이고 Docker 가
 * 30초에 죽이는데 조립은 몇 분이라 **배포할 때마다 반드시 중단된다.** 「가끔 죽는다」가
 * 아니라서, 설계의 중심이 「빠르게 하기」가 아니라 **「어디까지 갔는지 남기기」**다.
 *
 * ```
 * lease 를 건다          여기서 죽으면 → 만료 뒤 다시 집힌다
 * 조각 → FLAC → S3
 * merged_s3_key 저장     여기서 죽으면 → 조립만 다시. 입력이 불변이라 같은 결과
 * SUBMITTING 으로 옮김   잡 행 잠금 아래. 노트 삭제와 직렬화되는 자리 (APP-1390). 이 뒤의 종료 인터럽트·죽음은 실패로 마감한다 (APP-757)
 * 업체에 제출
 * provider_job_id 저장   여기 전에 죽으면 → **가장 나쁘다.** 잡이 도는데 우리가 모른다. 워치독이 실패로 마감한다
 * ```
 *
 * **트랜잭션을 안 연다.** 몇 분짜리 외부 작업을 한 트랜잭션으로 묶으면 커넥션 풀이 마른다 —
 * 상태를 쓰는 짧은 트랜잭션은 [DiarizationJobStateHandler] 가 연다.
 */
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

    /**
     * @return 집어서 끝까지 처리한 잡이 있었나. **없거나 이번엔 미뤘으면 `false`** 라 드레이너가 멈추고
     *   스케줄러가 다음 주기에 다시 깨운다. 미뤘는데 `true` 를 주면 lease 를 놓은 그 잡을 바로 되집어
     *   차단기가 열린 동안 쉼 없이 돈다.
     */
    operator fun invoke(): Boolean {
        // 키가 없으면 조립을 아예 시작하지 않는다. 조립까지 하고 제출에서 실패하면
        // 디스크만 쓰고 아무것도 안 남는다
        if (!properties.pyannote.enabled) return false
        val claimed = state.claim() ?: return false
        // 합본·인코딩·업로드·제출 줄은 jobId 만 적는다. 노트 타임라인에 묶이게 처리 동안 noteId 를 싣는다(APP-1362)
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
                    if (state.isDeletedWithNote(claimed.jobId)) {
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
        // 인터럽트 표시가 남으면 커넥션을 기다리다 또 끊겨 제출 뒤 잡이 lease 만료로 다시 집힌다
        Thread.interrupted()
        // 종료 중이라 DB 가 이미 닫혔을 수 있다. 못 써도 lease 만료에 다시 집히니 ERROR 알람을 울리지 않는다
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

    /** 업체 응답 본문을 안고 오는 예외는 스택 없이 상태 코드만 남긴다. 그 밖의 예상 못 한 실패는 스택을 붙인다. */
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

            // 업체가 받았다면 결과를 받을 곳이 없고 과금은 나간다 -- recordSubmitted 실패와 같이 사람이 봐야 한다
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
        // 실시간 적재가 S3 에 올리고 행을 남기기 전에 죽었으면 그 소리는 S3 에만 있다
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

    /** 올렸는지 모르므로 무조건 지운다(없는 키도 성공). 못 지우면 두 번째 정리가 줍는다. */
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

    /** `notes/{noteId}/` 하나가 삭제 뿌리다 — 노트를 지울 때 그 접두어만 쓸면 된다. */
    private fun mergedKey(noteId: String, jobId: String) = "notes/$noteId/merged/$jobId.flac"

    private companion object {
        const val SUBMIT_INTERRUPTED_REASON = "업체 제출 도중 종료 신호로 끊김"

        /**
         * 업체가 받아 가는 데 필요한 시간만. **자격증명 수명보다 짧아야 한다** —
         * EC2 Role 의 임시 자격증명이 만료되면 서명한 URL 도 같이 죽는다.
         */
        val PRESIGN_TTL: Duration = Duration.ofHours(1)
    }
}
