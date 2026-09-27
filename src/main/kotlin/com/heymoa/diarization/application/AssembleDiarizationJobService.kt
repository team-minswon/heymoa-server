package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.infra.DiarizationProperties
import com.heymoa.diarization.infra.pyannote.PyannoteApi
import com.heymoa.diarization.infra.pyannote.dto.DiarizeApiRequest
import com.heymoa.transcription.application.AudioIngestHandler
import com.heymoa.transcription.domain.CaptureContract
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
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
 * 업체에 제출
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
    private val api: PyannoteApi,
    private val properties: DiarizationProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** @return 집어서 처리한 잡이 있었나. 없으면 스케줄러가 다음 주기까지 쉰다. */
    operator fun invoke(): Boolean {
        // 키가 없으면 조립을 아예 시작하지 않는다. 조립까지 하고 제출에서 실패하면
        // 디스크만 쓰고 아무것도 안 남는다
        if (!properties.pyannote.enabled) return false
        val claimed = state.claim() ?: return false
        runCatching { process(claimed) }
            .onFailure { failure ->
                // **차단기가 막은 것은 실패가 아니라 「지금은 그만」이다.** 영구 실패로 마감하면
                // 방금 만든 합본을 버리고 그 회의를 끝내 버린다 -- 30초 뒤면 될 일을. 잡을
                // 그대로 두면 lease 가 만료되어 워치독이 다시 집는다.
                if (failure is CallNotPermittedException) {
                    log.warn(
                        "화자 분리 제출이 차단되어 다음 주기로 미룹니다: jobId={}, target={}",
                        claimed.jobId,
                        failure.causingCircuitBreakerName,
                    )
                    // **lease 를 놓아야 다음 주기가 집는다.** 안 놓으면 회로가 30초 뒤 열려도
                    // lease 만료(기본 15분)까지 이 잡만 멈춰 선다.
                    state.releaseLease(claimed.jobId, claimed.owner)
                    return@onFailure
                }
                log.error("화자 분리 조립 실패: jobId={}", claimed.jobId, failure)
                // **실패해도 확인 대기까지 보낸다.** 안 그러면 그 회의가 영영 멈춘다
                state.finish(claimed.jobId, DiarizationOutcome.FAILED, failure.message ?: failure::class.simpleName)
            }
        return true
    }

    private fun process(claimed: DiarizationJobStateHandler.Claimed) {
        // 실시간 적재가 S3 에 올리고 행을 남기기 전에 죽었으면 그 소리는 S3 에만 있다
        audioIngest.reconcileNote(claimed.noteId)
        val plan = planFactory.of(claimed.noteId)
        if (plan == null) {
            // 소리가 없다. **실패가 아니라** 「조립할 것이 없다」이고, 확인 대기로 보낸다
            log.info("조립할 소리가 없습니다: jobId={}", claimed.jobId)
            state.finish(claimed.jobId, DiarizationOutcome.SUCCEEDED)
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
            // 조립이 lease 를 넘겨 남이 다시 집었다. 여기서 제출하면 같은 회의를 두 번 낸다
            log.warn("lease 를 잃어 제출하지 않습니다: jobId={}, owner={}", claimed.jobId, claimed.owner)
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
        val response = api.diarize(
            DiarizeApiRequest(
                url = store.presignedGetUrl(key, PRESIGN_TTL),
                // 인프라에 등록하는 값이 아니라 **요청 본문의 필드**다
                webhook = properties.pyannote.webhookUrl,
                options = options,
            ),
        )
        // **응답을 받은 다음 줄에서 쓴다.**
        if (!state.recordSubmitted(claimed.jobId, claimed.owner, response.jobId)) {
            // 업체는 이미 받았다. 이 제출의 결과는 받을 곳이 없고 과금은 나간다 -- 사람이 봐야 한다
            log.error(
                "제출을 기록하지 못했습니다 -- 남이 먼저 제출했거나 lease 를 가져갔습니다: jobId={}, owner={}, providerJobId={}",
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

    /** `notes/{noteId}/` 하나가 삭제 뿌리다 — 노트를 지울 때 그 접두어만 쓸면 된다. */
    private fun mergedKey(noteId: String, jobId: String) = "notes/$noteId/merged/$jobId.flac"

    private companion object {
        /**
         * 업체가 받아 가는 데 필요한 시간만. **자격증명 수명보다 짧아야 한다** —
         * EC2 Role 의 임시 자격증명이 만료되면 서명한 URL 도 같이 죽는다.
         */
        val PRESIGN_TTL: Duration = Duration.ofHours(1)
    }
}
