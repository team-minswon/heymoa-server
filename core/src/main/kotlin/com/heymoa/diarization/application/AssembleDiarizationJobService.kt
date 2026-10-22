package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizeApiRequest
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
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
 * 업체에 제출            이 호출에 들어간 뒤의 종료 인터럽트는 lease 를 안 놓고 실패로 마감한다 (APP-757)
 * provider_job_id 저장   여기 전에 죽으면 → **가장 나쁘다.** 잡이 도는데 우리가 모른다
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
        val attempt = Attempt()
        var deferred = false
        runCatching { process(claimed, attempt) }
            .onFailure { failure ->
                // **차단기가 막은 것은 실패가 아니라 「지금은 그만」이다.** 영구 실패로 마감하면
                // 방금 만든 합본을 버리고 그 회의를 끝내 버린다 -- 30초 뒤면 될 일을. 잡을
                // 그대로 두면 lease 가 만료되어 워치독이 다시 집는다.
                val kind = AssemblyFailure.classify(failure)
                if (kind is AssemblyFailure.CircuitOpen) {
                    log.warn(
                        "화자 분리 제출 건너뜀: jobId={}, target={}, reason=circuit_open",
                        claimed.jobId,
                        kind.breakerName,
                    )
                    // **lease 를 놓아야 다음 주기가 집는다.** 안 놓으면 회로가 30초 뒤 열려도
                    // lease 만료(기본 15분)까지 이 잡만 멈춰 선다.
                    state.releaseLease(claimed.jobId, claimed.owner)
                    deferred = true
                    return@onFailure
                }
                // **종료(배포)로 끊긴 조립은 제출 전이면 실패가 아니다.** 확인 대기로 굳히면 재시도되지 않고 사람이 손으로
                // 화자를 단다. 제출이 시작됐으면 다시 내면 두 번 과금이라 실패로 마감한다(APP-757). 판정은 잡의 잠금 아래에서.
                // 종료 신호는 되살려 드레이너가 멈추게 한다.
                if (kind is AssemblyFailure.Interrupted) {
                    // 인터럽트 표시가 남으면 커넥션을 기다리다 또 끊겨 제출 뒤 잡이 lease 만료로 다시 집힌다
                    Thread.interrupted()
                    // 종료 중이라 DB 가 이미 닫혔을 수 있다. 못 써도 lease 만료에 다시 집히니 ERROR 알람을 울리지 않는다
                    runCatching {
                        state.interrupted(
                            claimed.jobId,
                            claimed.owner,
                            SUBMIT_INTERRUPTED_REASON,
                            attempt.submitStarted,
                        )
                    }
                        .onSuccess { logInterrupted(claimed, it) }
                        .onFailure { log.warn("화자 분리 잡 상태 기록 실패: jobId={}, reason=shutdown", claimed.jobId) }
                    Thread.currentThread().interrupt()
                    deferred = true
                    return@onFailure
                }
                // 즉시 정리가 조각을 먼저 지워 읽기가 깨진 것이다. 마감할 행도 없다
                if (!state.exists(claimed.jobId)) {
                    log.info("화자 분리 조립 건너뜀: jobId={}, noteId={}, reason=note_deleted", claimed.jobId, claimed.noteId)
                    discardMerged(claimed)
                    return@onFailure
                }
                logAssemblyFailure(claimed.jobId, failure)
                // **실패해도 확인 대기까지 보낸다.** 안 그러면 그 회의가 영영 멈춘다. lease 주인일 때만 --
                // 남이 다시 집은 뒤 늦게 실패한 작업자가 새 작업자의 잡을 덮지 못하게 한다
                state.finish(
                    claimed.jobId,
                    DiarizationOutcome.FAILED,
                    failure.message ?: failure::class.simpleName,
                    claimed.owner,
                )
            }
        return !deferred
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

    /** 이번 시도가 어디까지 갔나. 종료 인터럽트가 같은 스레드에서 오므로 메모리 표시로 충분하다. */
    private class Attempt {
        var submitStarted = false
    }

    private fun process(claimed: DiarizationJobStateHandler.Claimed, attempt: Attempt) {
        // 실시간 적재가 S3 에 올리고 행을 남기기 전에 죽었으면 그 소리는 S3 에만 있다
        audioIngest.reconcileNote(claimed.noteId)
        val plan = planFactory.of(claimed.noteId)
        if (plan == null) {
            // 소리가 없다. **실패가 아니라** 「조립할 것이 없다」이고, 확인 대기로 보낸다
            log.info("화자 분리 조립 건너뜀: jobId={}, reason=no_audio", claimed.jobId)
            state.finish(claimed.jobId, DiarizationOutcome.SUCCEEDED, owner = claimed.owner)
            return
        }

        val samples = plan.expectedBytes / CaptureContract.BYTES_PER_SAMPLE
        val key = mergedKey(claimed.noteId, claimed.jobId)
        val assembledAt = clock.instant()

        encoder.encode(
            feed = { pcm -> MergedAudioAssembler(source, properties.assemblePrefetch).assemble(plan, pcm) },
            use = { flac -> store.upload(key, flac) },
        )
        if (!state.recordMerged(claimed.jobId, claimed.owner, key, samples)) {
            skipSubmit(claimed, key)
            return
        }
        log.info(
            "합본 준비 완료: jobId={}, key={}, samples={}, elapsedMs={}",
            claimed.jobId,
            key,
            samples,
            Duration.between(assembledAt, clock.instant()).toMillis(),
        )

        val options = properties.pyannote.options.forMeeting(claimed.participantCount)
        val submittedAt = clock.instant()
        val request = DiarizeApiRequest(
            url = store.presignedGetUrl(key, PRESIGN_TTL),
            // 인프라에 등록하는 값이 아니라 **요청 본문의 필드**다
            webhook = properties.pyannote.webhookUrl,
            options = options,
        )
        // 합본 기록 뒤 서명하는 사이 노트가 지워졌으면 삭제된 회의 녹음을 업체에 내보내게 된다(APP-1390).
        // 확인 뒤 제출 사이의 창은 남는다 -- 아래 recordSubmitted 실패 분기가 받는다
        if (!state.holdsLease(claimed.jobId, claimed.owner)) {
            skipSubmit(claimed, key)
            return
        }
        // 여기부터는 업체가 받았을 수 있다. 끊겨도 다시 내지 않는다
        attempt.submitStarted = true
        val response = api.diarize(request)
        // **응답을 받은 다음 줄에서 쓴다.**
        if (!state.recordSubmitted(claimed.jobId, claimed.owner, response.jobId)) {
            // 제출 도중 노트가 지워졌다. 사용자의 정상 삭제라 알람이 아니다. 업체 쪽 결과는 받을 곳이 없어 버려진다
            if (!state.exists(claimed.jobId)) {
                store.delete(key)
                log.info(
                    "화자 분리 제출 기록 건너뜀: jobId={}, noteId={}, providerJobId={}, reason=note_deleted",
                    claimed.jobId,
                    claimed.noteId,
                    response.jobId,
                )
                return
            }
            // 업체는 이미 받았다. 이 제출의 결과는 받을 곳이 없고 과금은 나간다 -- 사람이 봐야 한다
            log.error(
                "화자 분리 제출 기록 실패: jobId={}, owner={}, providerJobId={}",
                claimed.jobId,
                claimed.owner,
                response.jobId,
            )
        }
        log.info(
            "화자 분리 제출 완료: jobId={}, providerJobId={}, maxSpeakers={}, elapsedMs={}",
            claimed.jobId,
            response.jobId,
            options.maxSpeakers,
            Duration.between(submittedAt, clock.instant()).toMillis(),
        )
    }

    /**
     * 제출하지 않고 끝낸다. 노트가 지워졌으면 합본을 지운다 -- 두 번째 정리보다 늦게 올린 합본이면 여기서 안 지우면 고아로 남는다.
     * 잡이 남아 있으면 조립이 lease 를 넘겨 남이 다시 집은 것이고, 여기서 제출하면 같은 회의를 두 번 낸다.
     */
    private fun skipSubmit(claimed: DiarizationJobStateHandler.Claimed, key: String) {
        if (!state.exists(claimed.jobId)) {
            store.delete(key)
            log.info(
                "합본 삭제 완료: jobId={}, noteId={}, key={}, reason=note_deleted",
                claimed.jobId,
                claimed.noteId,
                key,
            )
            return
        }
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
