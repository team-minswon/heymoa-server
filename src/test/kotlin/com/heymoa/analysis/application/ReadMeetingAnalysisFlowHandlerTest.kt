package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.infra.AnalysisProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import jakarta.validation.Validation
import tools.jackson.module.kotlin.jacksonMapperBuilder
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
        val grace = Duration.ofSeconds(15)
        val mapper = jacksonMapperBuilder().findAndAddModules().build()
        val validator = Validation.buildDefaultValidatorFactory().validator

        fun v2(status: String, vararg regions: String) =
            """{"schemaVersion":2,"runId":"0HZX2K7M9Q4AX","inputVersion":"v","status":"$status",""" +
                """"regions":[${regions.joinToString(",")}]}"""

        fun succeeded(region: String) =
            """{"region":"$region","status":"SUCCEEDED","resultVersion":"0HZX2K7M9Q4AV","result":{}}"""

        fun failed(region: String) = """{"region":"$region","status":"FAILED","error":{"code":"MODEL","message":"x"}}"""

        // 저장 전 요청의 생성 시각은 EPOCH 다. 시계를 거기서부터 민다
        fun flowAt(elapsed: Duration, callback: String? = null, rejected: Boolean = false): MeetingAnalysisFlowStatus {
            val legacy = mockk<AnalysisJobQueryDao> { every { findLatestResultByNoteId(NOTE_ID) } returns null }
            val reviews = mockk<MeetingReviewRepository> { every { findByNoteId(NOTE_ID) } returns null }
            val requests = mockk<MeetingAnalysisRequestRepository> {
                every { findLatestPrimaryByNoteId(NOTE_ID) } returns
                    MeetingAnalysisRequest.create("0HZX2K7M9Q4AR", NOTE_ID, "0HZX2K7M9Q4AU", "{}").apply {
                        callback?.let { storeCallback(it, Instant.EPOCH) }
                        if (rejected) reject(Instant.EPOCH, "fixture")
                    }
            }
            val handler = ReadMeetingAnalysisFlowHandler(
                notes = mockk(),
                legacy = legacy,
                reviews = reviews,
                requests = requests,
                receipts = MeetingAnalysisResponseReader(mapper, validator),
                diarizations = mockk(),
                input = mockk(),
                properties = AnalysisProperties(
                    ai = AnalysisProperties.AiProperties(URI.create("http://ai"), URI.create("http://server")),
                    requestTimeout = timeout,
                ),
                clock = Clock.fixed(Instant.EPOCH.plus(elapsed), ZoneOffset.UTC),
            )
            return handler(NOTE_ID)
        }

        // 요청 행이 없는 노트. 종료한 지 [sinceEnd] 가 지난 시각에 조회한다
        fun flowWithoutRequest(
            autoRequest: Boolean,
            sinceEnd: Duration,
            endedAt: Instant? = Instant.EPOCH,
            graceFor: Duration = grace,
            pending: CheckMeetingAnalysisInputHandler.Pending? = null,
        ): MeetingAnalysisFlowStatus {
            val ended = Instant.EPOCH
            val handler = ReadMeetingAnalysisFlowHandler(
                notes = mockk<NoteRepository> {
                    every { findById(NOTE_ID) } returns mockk<Note> {
                        every { meetingStatus } returns MeetingStatus.ENDED
                        every { meetingEndedAt } returns endedAt
                    }
                },
                legacy = mockk<AnalysisJobQueryDao> { every { findLatestResultByNoteId(NOTE_ID) } returns null },
                reviews = mockk<MeetingReviewRepository> { every { findByNoteId(NOTE_ID) } returns null },
                requests = mockk<MeetingAnalysisRequestRepository> {
                    every { findLatestPrimaryByNoteId(NOTE_ID) } returns null
                },
                receipts = MeetingAnalysisResponseReader(mapper, validator),
                diarizations = mockk(),
                input = mockk<CheckMeetingAnalysisInputHandler> { every { pending(NOTE_ID) } returns pending },
                properties = AnalysisProperties(
                    ai = AnalysisProperties.AiProperties(URI.create("http://ai"), URI.create("http://server")),
                    autoRequest = autoRequest,
                    autoRequestGrace = graceFor,
                    requestTimeout = timeout,
                ),
                clock = Clock.fixed(ended.plus(sinceEnd), ZoneOffset.UTC),
            )
            return handler(NOTE_ID)
        }

        describe("종료했는데 분석 입력이 준비 전이면") {
            val running = CheckMeetingAnalysisInputHandler.Pending("RUN_IN_PROGRESS")

            it("요청 상한 안에서는 화자 분리 중이다") {
                flowWithoutRequest(autoRequest = true, sinceEnd = timeout, pending = running) shouldBe
                    MeetingAnalysisFlowStatus.DIARIZING
            }

            it("요청 상한을 넘기면 무기한 처리 중이 아니라 분석 실패다") {
                flowWithoutRequest(autoRequest = true, sinceEnd = timeout.plusMillis(1), pending = running) shouldBe
                    MeetingAnalysisFlowStatus.ANALYSIS_FAILED
            }
        }

        describe("종료했는데 요청 행이 아직 없으면") {
            it("자동 요청이 켜져 있고 종료 직후 틈 안이면 분석 중이다") {
                flowWithoutRequest(autoRequest = true, sinceEnd = Duration.ZERO) shouldBe
                    MeetingAnalysisFlowStatus.ANALYZING
                flowWithoutRequest(autoRequest = true, sinceEnd = grace.minusMillis(1)) shouldBe
                    MeetingAnalysisFlowStatus.ANALYZING
            }

            it("틈이 지나도 행이 없으면 자동 요청이 안 만들어진 것이라 요청 전이다") {
                flowWithoutRequest(autoRequest = true, sinceEnd = grace) shouldBe
                    MeetingAnalysisFlowStatus.NOT_REQUESTED
            }

            it("종료 시각이 시계 어긋남으로 한참 미래면 틈을 늘리지 않고 요청 전이다") {
                flowWithoutRequest(autoRequest = true, sinceEnd = Duration.ofMinutes(-10)) shouldBe
                    MeetingAnalysisFlowStatus.NOT_REQUESTED
                // 태스크 사이의 작은 어긋남은 틈 안으로 본다
                flowWithoutRequest(autoRequest = true, sinceEnd = Duration.ofMillis(-200)) shouldBe
                    MeetingAnalysisFlowStatus.ANALYZING
            }

            it("종료 시각이 없거나 틈이 0이면 틈을 두지 않는다") {
                flowWithoutRequest(autoRequest = true, sinceEnd = Duration.ZERO, endedAt = null) shouldBe
                    MeetingAnalysisFlowStatus.NOT_REQUESTED
                flowWithoutRequest(autoRequest = true, sinceEnd = Duration.ZERO, graceFor = Duration.ZERO) shouldBe
                    MeetingAnalysisFlowStatus.NOT_REQUESTED
            }

            it("자동 요청이 꺼져 있으면 틈을 두지 않고 바로 요청 전이다") {
                flowWithoutRequest(autoRequest = false, sinceEnd = Duration.ZERO) shouldBe
                    MeetingAnalysisFlowStatus.NOT_REQUESTED
            }
        }

        describe("종결한 요청은") {
            it("RELATIONS 가 실패해도 SUMMARY 가 있으면 검토 가능이다") {
                flowAt(Duration.ZERO, v2("TERMINAL", succeeded("SUMMARY"), failed("RELATIONS"))) shouldBe
                    MeetingAnalysisFlowStatus.REVIEWABLE
            }

            it("SUMMARY 와 RELATIONS 가 모두 실패했을 때만 분석 실패다") {
                flowAt(Duration.ZERO, v2("TERMINAL", failed("SUMMARY"), failed("RELATIONS"))) shouldBe
                    MeetingAnalysisFlowStatus.ANALYSIS_FAILED
            }
        }

        describe("종결 전에 멈춘 요청은") {
            it("SUMMARY 가 정해졌으면 상한을 넘기거나 거절돼도 검토 가능이다") {
                flowAt(timeout.plusMillis(1), v2("RUNNING", succeeded("SUMMARY"))) shouldBe
                    MeetingAnalysisFlowStatus.REVIEWABLE
                flowAt(Duration.ZERO, v2("RUNNING", succeeded("SUMMARY")), rejected = true) shouldBe
                    MeetingAnalysisFlowStatus.REVIEWABLE
            }

            it("SUMMARY 없이 상한을 넘기면 분석 실패이고 상한 안이면 분석 중이다") {
                flowAt(timeout.plusMillis(1), v2("RUNNING", failed("RELATIONS"))) shouldBe
                    MeetingAnalysisFlowStatus.ANALYSIS_FAILED
                flowAt(timeout, v2("RUNNING", succeeded("SUMMARY"))) shouldBe MeetingAnalysisFlowStatus.ANALYZING
            }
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
