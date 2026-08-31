package com.heymoa.analysis.application

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.HeymoaAiApi
import com.heymoa.analysis.infra.ai.dto.AnalysisAcceptedApiResponse
import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedger
import com.heymoa.diarization.application.SpeakerContextHandler
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.springframework.core.task.SyncTaskExecutor
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.RestClientException
import java.net.URI
import java.nio.charset.StandardCharsets

/** 제출된 작업을 실행하지 않고 붙잡아 둔다 — 호출 스레드가 무엇을 하고 반환했는지를 본다. */
private class CapturingTaskExecutor : TaskExecutor {
    var captured: Runnable? = null

    override fun execute(task: Runnable) {
        captured = task
    }
}

/** heymoa-ai가 계약대로 `{code, message}`를 실어 돌려주는 400을 만든다. */
private fun badRequest(body: String): HttpClientErrorException = HttpClientErrorException.create(
    HttpStatus.BAD_REQUEST,
    "Bad Request",
    HttpHeaders.EMPTY,
    body.toByteArray(StandardCharsets.UTF_8),
    StandardCharsets.UTF_8,
)

private val speakerContext = mockk<SpeakerContextHandler> {
    // 화자가 없는 회의가 기본이다 — 담당자를 못 뽑는 상태
    every { of(any(), any()) } returns
        SpeakerContextHandler.SpeakerContext(SpeakerContextHandler.State.NONE, emptyMap())
}

class AnalysisDispatchHandlerTest :
    DescribeSpec({
        val api = mockk<HeymoaAiApi>()
        val transcriptQueryDao = mockk<TranscriptQueryDao>()
        val statusHandler = mockk<AnalysisJobStatusHandler>()
        val candidateLedgerHandler = mockk<GetOrCaptureAnalysisCandidateLedgerHandler>()
        val properties = AnalysisProperties(
            AnalysisProperties.AiProperties(
                baseUrl = URI("http://ai.test"),
                callbackBaseUrl = URI("http://server.test"),
            ),
        )
        // 맨 ObjectMapper()가 아니라 kotlin 모듈이 붙은 것을 쓴다. Spring Boot가 주는 것과 같다 —
        // 맨 것으로는 data class를 못 만들어서, 프로덕션에서는 읽히는 오류 본문이 여기서만 안 읽힌다.
        // 워치독 경로(`dispatch`)는 그대로 동기다 — 아래 분류 케이스는 전부 그 경로를 본다.
        val handler = AnalysisDispatchHandler(
            api,
            transcriptQueryDao,
            statusHandler,
            properties,
            jacksonObjectMapper(),
            speakerContext,
            candidateLedgerHandler,
            SyncTaskExecutor(),
        )
        val job = AnalysisJobResult("0K9GVJT2C4Q1Z", "0HZX2K7M9Q4AB", AnalysisJobStatus.PENDING)
        val segments = listOf(
            TranscriptSegmentProjection("0SEG000000001", "0SES000000001", 1, "안건 공유", 0, 1200, null, null),
        )

        beforeEach {
            clearMocks(api, transcriptQueryDao, statusHandler, candidateLedgerHandler)
            every { candidateLedgerHandler(job.analysisId, job.noteId) } returns
                AnalysisCandidateLedger("a".repeat(64), emptyList())
        }

        describe("디스패치가 202를 받으면") {
            it("계약 payload를 보내고 잡을 RUNNING으로 전이한다") {
                val captured = slot<CreateAnalysisApiRequest>()
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(capture(captured)) } returns
                    AnalysisAcceptedApiResponse("0K9GVJT2C4Q1Z", "ACCEPTED")
                every { statusHandler.markRunning("0K9GVJT2C4Q1Z") } just Runs

                handler.dispatch(job)

                captured.captured.analysisId shouldBe "0K9GVJT2C4Q1Z"
                captured.captured.noteId shouldBe "0HZX2K7M9Q4AB"
                captured.captured.callbackUrl shouldBe
                    "http://server.test/internal/v1/callbacks/analyses/0K9GVJT2C4Q1Z"
                // segmentId가 빠지면 heymoa-ai가 근거를 되돌릴 수 없다 — DAO가 이미 갖고 있으므로
                // 매핑에서 흘리지 않았는지를 본다.
                captured.captured.segments.single().segmentId shouldBe "0SEG000000001"
                captured.captured.segments.single().startMs shouldBe 0L
                captured.captured.segments.single().endMs shouldBe 1200L
                verify(exactly = 1) { statusHandler.markRunning("0K9GVJT2C4Q1Z") }
            }
        }

        // **발화 단위로 고친 담당자가 요약에도 가야 한다** (V41). 전사 화면과 복사본은 개별
        // 지정을 따르는데 여기만 라벨을 따르면, 사람이 화면에서 고친 담당자가 요약에만 옛
        // 이름으로 박힌다 — 되짚을 근거가 있는 쪽과 없는 쪽이 서로 다른 말을 한다.
        describe("발화에 개별 화자 지정이 있으면") {
            it("라벨의 이름이 아니라 그 사람 이름을 싣는다") {
                val overridden = listOf(
                    TranscriptSegmentProjection(
                        "0SEG000000001",
                        "0SES000000001",
                        1,
                        "안건 공유",
                        0,
                        1200,
                        "A",
                        "0PAR000000001",
                    ),
                )
                every { speakerContext.of("0HZX2K7M9Q4AB", setOf("0PAR000000001")) } returns
                    SpeakerContextHandler.SpeakerContext(
                        SpeakerContextHandler.State.NAMED,
                        mapOf("A" to "김민수"),
                        mapOf("0PAR000000001" to "박서준"),
                    )
                val captured = slot<CreateAnalysisApiRequest>()
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns overridden
                every { api.createAnalysis(capture(captured)) } returns
                    AnalysisAcceptedApiResponse("0K9GVJT2C4Q1Z", "ACCEPTED")
                every { statusHandler.markRunning("0K9GVJT2C4Q1Z") } just Runs

                handler.dispatch(job)

                captured.captured.segments.single().speaker shouldBe "박서준"
            }
        }

        describe("전사가 한 행도 없으면") {
            // 이전에는 빈 배열로 그대로 디스패치했다. 그런데 heymoa-ai 계약은 segments가 비면
            // 400이라(분석할 게 없으니 LLM을 안 부르는 것이 맞다), 그 디스패치는 확정 400이었다.
            // 400은 삼켜져서 워치독이 10분 뒤 재시도하고 다시 10분 뒤 WATCHDOG_TIMEOUT으로 끝났다.
            // 유저는 20분을 기다린 끝에 진짜 이유가 아니라 타임아웃을 봤다.
            it("heymoa-ai를 호출하지 않고 즉시 FAILED로 마감한다") {
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns emptyList()
                every { statusHandler.markFailed(any(), any(), any()) } just Runs

                handler.dispatch(job)

                verify(exactly = 0) { api.createAnalysis(any()) }
                verify(exactly = 0) { statusHandler.markRunning(any()) }
                verify(exactly = 1) { statusHandler.markFailed("0K9GVJT2C4Q1Z", "EMPTY_TRANSCRIPT", any()) }
            }
        }

        describe("heymoa-ai가 400을 돌려주면") {
            // 재시도해도 payload가 같으니 결과도 같다. 워치독에 넘기면 20분을 헛돈다.
            it("워치독에 넘기지 않고 즉시 FAILED로 확정한다") {
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(any()) } throws
                    badRequest("""{"code":"INVALID_REQUEST","message":"전사가 비었다"}""")
                every { statusHandler.markFailed(any(), any(), any()) } just Runs

                handler.dispatch(job)

                verify(exactly = 0) { statusHandler.markRunning(any()) }
                verify(exactly = 1) { statusHandler.markFailed("0K9GVJT2C4Q1Z", "INVALID_REQUEST", "전사가 비었다") }
            }

            it("429는 확정하지 않고 워치독에 맡긴다") {
                // 4xx라고 전부 종료로 보면 안 된다. 워치독은 PENDING/RUNNING만 조회하므로
                // 여기서 FAILED로 만들면 회복 가능한 잡이 영영 재시도되지 않는다.
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(any()) } throws
                    HttpClientErrorException.create(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Too Many Requests",
                        HttpHeaders.EMPTY,
                        ByteArray(0),
                        null,
                    )

                handler.dispatch(job)

                verify(exactly = 0) { statusHandler.markFailed(any(), any(), any()) }
                verify(exactly = 0) { statusHandler.markRunning(any()) }
            }

            it("배포 중 404도 확정하지 않는다") {
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(any()) } throws
                    HttpClientErrorException.create(
                        HttpStatus.NOT_FOUND,
                        "Not Found",
                        HttpHeaders.EMPTY,
                        ByteArray(0),
                        null,
                    )

                handler.dispatch(job)

                verify(exactly = 0) { statusHandler.markFailed(any(), any(), any()) }
            }

            it("본문이 계약 형식이 아니어도 FAILED로 확정한다") {
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(any()) } throws badRequest("<html>gateway</html>")
                every { statusHandler.markFailed(any(), any(), any()) } just Runs

                handler.dispatch(job)

                verify(exactly = 1) { statusHandler.markFailed("0K9GVJT2C4Q1Z", any(), any()) }
            }
        }

        describe("디스패치가 실패하면") {
            it("5xx는 삼키고 워치독에 맡긴다") {
                // 서버 장애는 재시도할 가치가 있다. 여기서 FAILED로 확정하면 회복 가능한
                // 회의가 죽는다.
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(any()) } throws
                    HttpServerErrorException.create(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "err",
                        HttpHeaders.EMPTY,
                        ByteArray(0),
                        null,
                    )

                handler.dispatch(job)

                verify(exactly = 0) { statusHandler.markRunning(any()) }
                verify(exactly = 0) { statusHandler.markFailed(any(), any(), any()) }
            }

            it("연결 실패는 삼키고 상태를 바꾸지 않는다") {
                // 상태 코드를 못 받은 경우다. 접수됐는데 응답만 유실됐을 수도 있어서
                // FAILED로 단정하면 안 된다.
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(any()) } throws RestClientException("connection refused")

                handler.dispatch(job)

                verify(exactly = 0) { statusHandler.markRunning(any()) }
                verify(exactly = 0) { statusHandler.markFailed(any(), any(), any()) }
            }

            it("세그먼트 조회 실패도 예외를 삼키고 상태를 바꾸지 않는다") {
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } throws RuntimeException("db error")

                handler.dispatch(job)

                verify(exactly = 0) { statusHandler.markRunning(any()) }
                verify(exactly = 0) { statusHandler.markFailed(any(), any(), any()) }
            }

            it("markRunning 전이 실패도 예외를 삼키고 전파하지 않는다") {
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(any()) } returns
                    AnalysisAcceptedApiResponse("0K9GVJT2C4Q1Z", "ACCEPTED")
                every { statusHandler.markRunning("0K9GVJT2C4Q1Z") } throws RuntimeException("db error")

                handler.dispatch(job)

                verify(exactly = 1) { statusHandler.markRunning("0K9GVJT2C4Q1Z") }
            }
        }

        describe("컨트롤러 경로(dispatchAsync)는") {
            // 이것이 이 분리의 전부다 — 202를 돌려주는 스레드가 heymoa-ai 왕복을 기다리면
            // 회의 종료 응답이 외부 서비스의 지연만큼 늦어진다.
            it("호출 스레드에서는 아무것도 하지 않고 executor에 넘긴다") {
                val executor = CapturingTaskExecutor()
                val asyncHandler = AnalysisDispatchHandler(
                    api,
                    transcriptQueryDao,
                    statusHandler,
                    properties,
                    jacksonObjectMapper(),
                    speakerContext,
                    candidateLedgerHandler,
                    executor,
                )
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(any()) } returns
                    AnalysisAcceptedApiResponse("0K9GVJT2C4Q1Z", "ACCEPTED")
                every { statusHandler.markRunning("0K9GVJT2C4Q1Z") } just Runs

                asyncHandler.dispatchAsync(job)

                verify(exactly = 0) { transcriptQueryDao.findAllByNoteId(any()) }
                verify(exactly = 0) { api.createAnalysis(any()) }

                // 넘긴 작업은 워커에서 같은 dispatch를 그대로 수행한다
                executor.captured!!.run()

                verify(exactly = 1) { api.createAnalysis(any()) }
                verify(exactly = 1) { statusHandler.markRunning("0K9GVJT2C4Q1Z") }
            }

            it("executor가 거부해도 예외를 던지지 않고 잡을 워치독에 남긴다") {
                // 거부는 큐 포화나 종료 중에 난다. 여기서 예외가 새면 이미 커밋된 잡을 만든
                // 요청이 500이 되고, FAILED로 확정하면 회복 가능한 잡이 영영 재시도되지 않는다.
                val rejectingHandler = AnalysisDispatchHandler(
                    api,
                    transcriptQueryDao,
                    statusHandler,
                    properties,
                    jacksonObjectMapper(),
                    speakerContext,
                    candidateLedgerHandler,
                    { _: Runnable -> throw TaskRejectedException("큐가 찼다") },
                )

                shouldNotThrowAny { rejectingHandler.dispatchAsync(job) }

                verify(exactly = 0) { statusHandler.markFailed(any(), any(), any()) }
                verify(exactly = 0) { statusHandler.markRunning(any()) }
            }
        }
    })
