package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.ai.AnalysisProperties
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

/**
 * 콜백이 끝내 안 온 요청의 만료만 본다. 행을 고르는 쿼리와 나머지 갈래는 [ReadMeetingAnalysisFlowHandlerIT] 가 본다 —
 * 그쪽은 시계가 진짜라 30분 뒤를 만들 수 없다.
 */
class ReadMeetingAnalysisFlowHandlerTest :
    DescribeSpec({
        val timeout = Duration.ofMinutes(30)

        // 저장 전 요청의 생성 시각은 EPOCH 다. 시계를 거기서부터 민다
        fun flowAt(elapsed: Duration): MeetingAnalysisFlowStatus {
            val legacy = mockk<AnalysisJobQueryDao> { every { findLatestResultByNoteId(NOTE_ID) } returns null }
            val reviews = mockk<MeetingReviewRepository> { every { findByNoteId(NOTE_ID) } returns null }
            val requests = mockk<MeetingAnalysisRequestRepository> {
                every { findLatestByNoteIdRequesting(NOTE_ID, MeetingAnalysisRegion.RELATIONS) } returns
                    MeetingAnalysisRequest.create("0HZX2K7M9Q4AR", NOTE_ID, "0HZX2K7M9Q4AU", "{}")
            }
            val handler = ReadMeetingAnalysisFlowHandler(
                notes = mockk(),
                legacy = legacy,
                reviews = reviews,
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
            return handler(NOTE_ID)
        }

        describe("콜백이 없는 최신 요청은") {
            it("상한까지는 분석 중이다") {
                flowAt(timeout) shouldBe MeetingAnalysisFlowStatus.ANALYZING
            }

            it("상한을 넘으면 분석 실패다") {
                flowAt(timeout.plusMillis(1)) shouldBe MeetingAnalysisFlowStatus.ANALYSIS_FAILED
            }
        }
    })
