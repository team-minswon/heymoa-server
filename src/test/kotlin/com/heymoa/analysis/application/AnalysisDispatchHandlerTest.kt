package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.HeymoaAiApi
import com.heymoa.analysis.infra.ai.dto.AnalysisAcceptedApiResponse
import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.springframework.web.client.RestClientException
import java.net.URI

class AnalysisDispatchHandlerTest :
    DescribeSpec({
        val api = mockk<HeymoaAiApi>()
        val transcriptQueryDao = mockk<TranscriptQueryDao>()
        val statusHandler = mockk<AnalysisJobStatusHandler>()
        val properties = AnalysisProperties(
            AnalysisProperties.AiProperties(
                baseUrl = URI("http://ai.test"),
                callbackBaseUrl = URI("http://server.test"),
            ),
        )
        val handler = AnalysisDispatchHandler(api, transcriptQueryDao, statusHandler, properties)
        val job = AnalysisJobResult("0K9GVJT2C4Q1Z", "0HZX2K7M9Q4AB", AnalysisJobStatus.PENDING)
        val segments = listOf(
            TranscriptSegmentProjection("0SEG000000001", "0SES000000001", 1, "안건 공유", 0, 1200),
        )

        beforeEach {
            clearMocks(api, transcriptQueryDao, statusHandler)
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
                captured.captured.segments.single().startMs shouldBe 0L
                captured.captured.segments.single().endMs shouldBe 1200L
                verify(exactly = 1) { statusHandler.markRunning("0K9GVJT2C4Q1Z") }
            }

            it("세그먼트가 없어도 빈 배열로 정상 디스패치한다") {
                val captured = slot<CreateAnalysisApiRequest>()
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns emptyList()
                every { api.createAnalysis(capture(captured)) } returns
                    AnalysisAcceptedApiResponse("0K9GVJT2C4Q1Z", "ACCEPTED")
                every { statusHandler.markRunning("0K9GVJT2C4Q1Z") } just Runs

                handler.dispatch(job)

                captured.captured.segments shouldBe emptyList()
                verify(exactly = 1) { statusHandler.markRunning("0K9GVJT2C4Q1Z") }
            }
        }

        describe("디스패치가 실패하면") {
            it("예외를 삼키고 상태를 바꾸지 않는다") {
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(any()) } throws RestClientException("connection refused")

                handler.dispatch(job)

                verify(exactly = 0) { statusHandler.markRunning(any()) }
            }

            it("세그먼트 조회 실패도 예외를 삼키고 상태를 바꾸지 않는다") {
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } throws RuntimeException("db error")

                handler.dispatch(job)

                verify(exactly = 0) { statusHandler.markRunning(any()) }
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
    })
