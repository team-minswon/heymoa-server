package com.heymoa.analysis.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.infra.AnalysisDispatchExecutorConfig.Companion.ANALYSIS_DISPATCH_EXECUTOR
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.HeymoaAiApi
import com.heymoa.analysis.infra.ai.dto.AnalysisErrorApiResponse
import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import com.heymoa.analysis.infra.ai.dto.SegmentPayload
import com.heymoa.diarization.application.SpeakerContextHandler
import com.heymoa.transcription.application.TranscriptQueryDao
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpClientErrorException
import java.util.concurrent.RejectedExecutionException

/**
 * 분석 잡을 heymoa-ai로 보낸다. 실패를 **재시도할 가치가 있는 것과 없는 것으로 가른다.**
 *
 * 이전에는 전부 삼키고 잡을 살려뒀다. 그러면 400처럼 재시도해도 결과가 같은 실패에서도
 * 워치독이 10분 뒤 같은 payload로 재디스패치하고 다시 10분 뒤 WATCHDOG_TIMEOUT으로 마감했다.
 * 유저는 20분을 기다린 끝에 진짜 이유가 아니라 타임아웃을 봤다.
 *
 * | 무엇이 일어났나 | 어떻게 처리하나 | 왜 |
 * |---|---|---|
 * | 전사 0행 | 호출 없이 즉시 FAILED | 계약상 확정 400이다. 보낼 것이 없다 |
 * | 400 | 즉시 FAILED (ai가 준 사유 그대로) | payload가 같으면 결과도 같다 |
 * | 그 밖의 4xx | 삼키고 워치독에 맡김 | 429·배포 중 404는 회복된다. 앞단에서 온 것이다 |
 * | 5xx·타임아웃·연결 실패 | 삼키고 워치독에 맡김 | 회복 가능하다. 여기서 죽이면 회의를 잃는다 |
 *
 * 마지막 행이 급소다. **상태 코드를 못 받은 실패는 FAILED로 단정하지 않는다** — 접수는
 * 됐는데 응답만 유실됐을 수 있고, 그때 확정하면 정상 처리된 분석을 실패로 덮는다.
 */
@Component
class AnalysisDispatchHandler(
    private val api: HeymoaAiApi,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val statusHandler: AnalysisJobStatusHandler,
    private val properties: AnalysisProperties,
    private val objectMapper: ObjectMapper,
    private val speakerContext: SpeakerContextHandler,
    private val candidateLedgerHandler: GetOrCaptureAnalysisCandidateLedgerHandler,
    @Qualifier(ANALYSIS_DISPATCH_EXECUTOR) private val dispatchExecutor: TaskExecutor,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * **요청 스레드에서 부르는 경로.** 컨트롤러는 잡을 만든 트랜잭션이 커밋된 뒤 이것을 부르고
     * 곧바로 202를 돌려준다 — heymoa-ai 왕복은 executor에서 돈다.
     *
     * 워치독([RetryStaleAnalysisJobsService])은 이것이 아니라 [dispatch]를 그대로 부른다.
     * 이미 스케줄러 스레드라 넘길 이유가 없고, 넘기면 오히려 해롭다 — 워치독은 배치를 순차로
     * 돌면서 `prepareRetry`로 **재시도 횟수를 먼저 소모**하는데, 그 뒤 큐 거부로 디스패치가
     * 사라지면 그 잡은 다음 sweep에서 재시도 없이 WATCHDOG_TIMEOUT으로 마감된다.
     */
    fun dispatchAsync(job: AnalysisJobResult) {
        try {
            dispatchExecutor.execute { dispatch(job) }
        } catch (e: RejectedExecutionException) {
            // 큐 포화·종료 중 거부. 잡은 PENDING으로 남아 있으므로 워치독이 회수한다 —
            // 여기서 FAILED로 확정하면 회복 가능한 회의를 죽인다.
            //
            // 예상된 거부라 스택트레이스를 붙이지 않는다(rule `logging`). 포화는 요청마다
            // 터지므로 스택을 붙이면 가장 바쁠 때 로그 부피가 몇십 배가 된다.
            log.warn(
                "분석 디스패치 접수 실패, 상태 유지 (워치독 재시도 대상): analysisId={}, noteId={}, reason={}",
                job.analysisId,
                job.noteId,
                e.message,
            )
        }
    }

    fun dispatch(job: AnalysisJobResult) {
        val candidateLedger = runCatching { candidateLedgerHandler(job.analysisId, job.noteId) }
            .getOrElse { e ->
                log.warn(
                    "후보 원장 snapshot 저장 실패, 상태 유지 (워치독 재시도 대상): analysisId={}, noteId={}",
                    job.analysisId,
                    job.noteId,
                    e,
                )
                return
            }
        val segments = runCatching { transcriptQueryDao.findAllByNoteId(job.noteId) }
            .getOrElse { e ->
                log.warn(
                    "전사 조회 실패, 상태 유지 (워치독 재시도 대상): analysisId={}, noteId={}",
                    job.analysisId,
                    job.noteId,
                    e,
                )
                return
            }

        if (segments.isEmpty()) {
            // 확정 전사가 하나도 없는 회의다(마이크 미인식 등). heymoa-ai 계약은 segments가
            // 비면 400이라 보내봐야 확정 실패다. 호출도 재시도도 없이 그 자리에서 마감한다.
            log.warn(
                "전사가 한 행도 없어 분석을 시작하지 않는다: analysisId={}, noteId={}",
                job.analysisId,
                job.noteId,
            )
            markFailedQuietly(job, EMPTY_TRANSCRIPT_CODE, EMPTY_TRANSCRIPT_MESSAGE)
            return
        }

        // 화자가 붙었으면 이름(또는 라벨)을 함께 싣는다 (APP-421). 안 실으면 모델이
        // 「제가 할게요」의 「제가」에 앞 문맥의 이름을 끌어다 붙인다
        // 발화 단위로 고친 담당자도 함께 넘긴다 — 화면에서 고친 이름이 요약에만 옛 이름으로
        // 박히면, 되짚을 근거가 있는 쪽(전사)과 없는 쪽(요약)이 서로 다른 말을 한다.
        val speakers = speakerContext.of(
            job.noteId,
            segments.mapNotNullTo(mutableSetOf()) { it.assignedParticipantId },
        )
        val request = CreateAnalysisApiRequest(
            analysisId = job.analysisId,
            noteId = job.noteId,
            callbackUrl = "${properties.ai.callbackBaseUrl}/internal/v1/callbacks/analyses/${job.analysisId}",
            speakerState = speakers.state.name,
            // segmentId를 반드시 실어 보낸다 — 근거(evidence)가 가리키는 대상이고, 이것이 없으면
            // 분석 항목이 어느 발화에서 나왔는지 되짚을 수 없다.
            segments = segments.map {
                SegmentPayload(
                    segmentId = it.segmentId,
                    text = it.text,
                    startMs = it.startedAtMs,
                    endMs = it.endedAtMs,
                    speaker = speakers.nameOf(it.speakerLabel, it.assignedParticipantId),
                )
            },
            candidateLedger = candidateLedger,
        )

        runCatching { api.createAnalysis(request) }.fold(
            onSuccess = {
                runCatching { statusHandler.markRunning(job.analysisId) }.onFailure { e ->
                    // 접수는 됐다. 상태만 못 옮겼으니 콜백이나 워치독이 이어받는다.
                    log.warn("접수 후 markRunning 실패: analysisId={}", job.analysisId, e)
                }
            },
            onFailure = { e -> onDispatchFailure(job, e) },
        )
    }

    private fun onDispatchFailure(job: AnalysisJobResult, e: Throwable) {
        // **400만 종료로 본다.** 4xx 전체를 확정 실패로 처리하면 429나 배포 중 404처럼
        // 회복 가능한 응답까지 터미널이 되고, 워치독은 PENDING/RUNNING만 조회하므로
        // 그 잡은 영영 재시도되지 않는다. 계약상 /analyses가 내는 클라이언트 오류는
        // 400(payload 검증 실패) 하나뿐이고, 나머지 4xx는 앞단에서 온 것이다.
        if (e !is HttpClientErrorException || e.statusCode != HttpStatus.BAD_REQUEST) {
            log.warn(
                "분석 디스패치 실패, 상태 유지 (워치독 재시도 대상): analysisId={}, noteId={}",
                job.analysisId,
                job.noteId,
                e,
            )
            return
        }
        val (code, message) = e.parsedError()
        log.warn(
            "heymoa-ai가 {}를 반환해 분석을 즉시 실패로 마감한다: analysisId={}, code={}, message={}",
            e.statusCode,
            job.analysisId,
            code,
            message,
        )
        markFailedQuietly(job, code, message)
    }

    /**
     * 계약상 4xx 본문은 `{code, message}`다. 아니면 상태 코드만으로 사유를 만든다.
     *
     * `getResponseBodyAs`를 쓰지 않는다. 그건 RestClient가 예외를 만들 때 붙여주는 변환
     * 함수에 기대는데, 그 함수가 없으면(다른 경로로 만들어진 예외) 조용히 null을 준다.
     * 그러면 유저는 heymoa-ai가 알려준 진짜 사유 대신 늘 기본 문구를 보게 된다.
     */
    private fun HttpClientErrorException.parsedError(): Pair<String, String> {
        val body = runCatching {
            objectMapper.readValue(responseBodyAsString, AnalysisErrorApiResponse::class.java)
        }.getOrNull()
        val code = body?.code?.takeIf { it.isNotBlank() } ?: REJECTED_CODE
        val message = body?.message?.takeIf { it.isNotBlank() }
            ?: "heymoa-ai가 요청을 거절했습니다 (${statusCode.value()})."
        return code to message
    }

    /**
     * 상태 전이 실패가 디스패치 흐름을 깨뜨리지 않게 한다. 여기서 예외가 새면 워치독 sweep이
     * 남은 잡을 못 돌고 통째로 멈춘다.
     */
    private fun markFailedQuietly(job: AnalysisJobResult, code: String, message: String) {
        runCatching { statusHandler.markFailed(job.analysisId, code, message) }.onFailure { e ->
            log.warn("실패 전이에 실패했다, 워치독이 이어받는다: analysisId={}", job.analysisId, e)
        }
    }

    companion object {
        internal const val EMPTY_TRANSCRIPT_CODE = "EMPTY_TRANSCRIPT"
        private const val EMPTY_TRANSCRIPT_MESSAGE = "확정된 전사가 없어 분석할 내용이 없습니다."
        private const val REJECTED_CODE = "AI_REJECTED"
    }
}
