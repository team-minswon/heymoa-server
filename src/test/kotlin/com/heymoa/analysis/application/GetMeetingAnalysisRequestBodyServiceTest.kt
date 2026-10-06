package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.ai.AnalysisProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

private const val NOTE_ID = "0HZX2K7M9Q4AB"
private const val REQUEST_ID = "0HZX2K7M9Q4AR"
private const val NEWER_ID = "0HZX2K7M9Q4AS"
private const val BODY = """{"requestId":"0HZX2K7M9Q4AR","inputs":{"utterances":[]}}"""

/**
 * 흐름 상태가 분석 실패로 보는 요청은 ai 가 돌리지 않아야 한다. 판정은 진짜 [ReadMeetingAnalysisFlowHandler.statusOf] 를 지난다. 저장 전 요청의 생성 시각은 EPOCH 이므로 시계를 거기서부터 민다.
 * 실패 콜백·거절과 최신 행을 고르는 쿼리는 [com.heymoa.analysis.presentation.api.InternalMeetingAnalysisControllerApiTest] 가 본다.
 */
class GetMeetingAnalysisRequestBodyServiceTest :
    DescribeSpec({
        val timeout = Duration.ofMinutes(12)

        fun serviceAt(elapsed: Duration, newerId: String? = null): GetMeetingAnalysisRequestBodyService {
            val request = MeetingAnalysisRequest.create(REQUEST_ID, NOTE_ID, "0HZX2K7M9Q4AU", BODY)
            val latest = newerId?.let { MeetingAnalysisRequest.create(it, NOTE_ID, "0HZX2K7M9Q4AU", "{}") } ?: request
            val requests = mockk<MeetingAnalysisRequestRepository> {
                every { findById(REQUEST_ID) } returns request
                every { findLatestByNoteIdRequesting(NOTE_ID, any()) } returns latest
            }
            val flow = ReadMeetingAnalysisFlowHandler(
                notes = mockk(),
                legacy = mockk(),
                reviews = mockk(),
                requests = requests,
                receipts = mockk(),
                diarizations = mockk(),
                sessions = mockk(),
                properties = AnalysisProperties(
                    ai = AnalysisProperties.AiProperties(URI.create("http://ai"), URI.create("http://server")),
                    requestTimeout = timeout,
                ),
                clock = Clock.fixed(Instant.EPOCH.plus(elapsed), ZoneOffset.UTC),
            )
            return GetMeetingAnalysisRequestBodyService(requests, flow)
        }

        it("최신이고 상한 안이면 보관한 본문을 그대로 준다") {
            serviceAt(Duration.ofMinutes(1))(REQUEST_ID) shouldBe BODY
        }

        it("상한과 정확히 같은 시각에는 아직 분석 중이므로 본문을 준다") {
            serviceAt(timeout)(REQUEST_ID) shouldBe BODY
        }

        it("상한을 넘기면 404 다") {
            shouldThrow<MeetingAnalysisRequestNotFoundException> { serviceAt(timeout.plusMillis(1))(REQUEST_ID) }
        }

        it("새 요청에 밀렸으면 상한 안이어도 404 다") {
            shouldThrow<MeetingAnalysisRequestNotFoundException> {
                serviceAt(Duration.ofMinutes(1), newerId = NEWER_ID)(REQUEST_ID)
            }
        }
    })
