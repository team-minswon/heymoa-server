package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.analysis.infra.MeetingAnalysisLifecycleLog
import com.heymoa.analysis.infra.ai.MeetingAnalysisPayloadFactory
import com.heymoa.diarization.application.DiarizationViewQueryDao
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.shared.infra.AnalysisProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.springframework.context.ApplicationEventPublisher
import java.net.URI
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

private const val USER_ID = "0HZX2K7M9Q4AA"
private const val NOTE_ID = "0HZX2K7M9Q4AB"
private const val REQUEST_ID = "0HZX2K7M9Q4AC"
private val NOW = Instant.parse("2026-09-29T01:02:03Z")

class CaptureMeetingAnalysisRequestHandlerTest :
    DescribeSpec({
        val requests = mockk<MeetingAnalysisRequestRepository>(relaxed = true)
        val outbox = mockk<OutboxEventRepository>()
        val notes = mockk<NoteRepository>()
        val flow = mockk<ReadMeetingAnalysisFlowHandler> { every { relationsRetryable(any()) } returns false }
        val diarizations = mockk<DiarizationViewQueryDao> { every { jobStatus(any()) } returns null }
        val input = mockk<CheckMeetingAnalysisInputHandler>()

        fun flowOf(status: MeetingAnalysisFlowStatus) = MeetingAnalysisFlow(status, emptyList())
        val saved = slot<OutboxEvent>()

        val handler = CaptureMeetingAnalysisRequestHandler(
            mockk<ReadMeetingAnalysisSourceHandler> { every { this@mockk(USER_ID, NOTE_ID) } returns mockk() },
            requests,
            mockk<MeetingAnalysisPayloadFactory> {
                every { create(REQUEST_ID, any(), USER_ID, any(), any()) } returns
                    """{"b":1}"""
            },
            mockk<MeetingAnalysisLifecycleLog>(relaxed = true),
            notes,
            flow,
            outbox,
            mockk<PublishMeetingAnalysisChangedHandler>(relaxed = true),
            diarizations,
            AnalysisProperties(AnalysisProperties.AiProperties(URI.create("http://ai"), URI.create("http://server"))),
            mockk<ReadPriorNotesHandler> { every { read(NOTE_ID) } returns emptyList() },
            mockk<ApplicationEventPublisher>(relaxed = true),
            Clock.fixed(NOW, ZoneOffset.UTC),
            mockk<com.heymoa.shared.application.ProjectReader> {
                every { findByIdForUpdate(any()) } returns mockk()
            },
            input,
        )

        beforeTest {
            clearMocks(requests, outbox, notes, flow, input, answers = false)
            every { input.pending(NOTE_ID) } returns null
            saved.clear()
            every { flow.relationsRetryable(any()) } returns false
            every { diarizations.jobStatus(any()) } returns null
            every { outbox.save(capture(saved)) } answers { firstArg() }
            every { notes.findByIdForUpdate(NOTE_ID) } returns mockk()
            every { notes.findById(NOTE_ID) } returns mockk { every { projectId } returns "project" }
            every { requests.findLatestByNoteIdRequesting(NOTE_ID, any()) } returns null
            every { requests.findLatestPrimaryByNoteId(NOTE_ID) } returns null
        }

        describe("요청 행을 보관하면") {
            it("자동 요청은 같은 자리에서 식별자만 담은 발행 이벤트를 쓴다") {
                handler.automatic(USER_ID, NOTE_ID, REQUEST_ID, MeetingAnalysisStage.LEGACY) shouldBe true

                saved.captured.eventType shouldBe "MEETING_ANALYSIS_REQUESTED"
                saved.captured.aggregateId shouldBe REQUEST_ID
                saved.captured.payload shouldBe mapOf(
                    "requestId" to REQUEST_ID,
                    "noteId" to NOTE_ID,
                    "requestedAt" to "2026-09-29T01:02:03Z",
                )
            }

            it("요청 시각은 오프셋이 붙은 ISO-8601 이다") {
                handler.automatic(USER_ID, NOTE_ID, REQUEST_ID, MeetingAnalysisStage.LEGACY)

                // ai 는 오프셋 없는 시각(LocalDateTime 모양)을 거절한다
                val requestedAt = saved.captured.payload["requestedAt"] as String
                requestedAt shouldBe "2026-09-29T01:02:03Z"
                OffsetDateTime.parse(requestedAt).toInstant() shouldBe NOW
            }

            it("재요청도 발행 이벤트를 쓴다") {
                every { flow.flow(NOTE_ID) } returns flowOf(MeetingAnalysisFlowStatus.ANALYSIS_FAILED)

                handler.retryable(USER_ID, NOTE_ID, REQUEST_ID)

                saved.captured.aggregateId shouldBe REQUEST_ID
            }
        }

        describe("보관하지 않으면") {
            it("재요청이 거절되면 발행 이벤트도 없다") {
                every { flow.flow(NOTE_ID) } returns flowOf(MeetingAnalysisFlowStatus.REVIEWABLE)

                shouldThrow<MeetingAnalysisRequestConflictException> { handler.retryable(USER_ID, NOTE_ID, REQUEST_ID) }

                verify(exactly = 0) { outbox.save(any()) }
            }

            it("분석 실패 뒤 재요청도 입력이 준비 전이면 요청 행을 만들지 않는다") {
                every { flow.flow(NOTE_ID) } returns flowOf(MeetingAnalysisFlowStatus.ANALYSIS_FAILED)
                every { input.pending(NOTE_ID) } returns CheckMeetingAnalysisInputHandler.Pending("RUN_IN_PROGRESS")

                val error = shouldThrow<MeetingAnalysisRequestConflictException> {
                    handler.retryable(USER_ID, NOTE_ID, REQUEST_ID)
                }

                error.reasons shouldBe listOf(MeetingAnalysisConflictReason.INPUT_NOT_READY)
                verify(exactly = 0) { requests.save(any()) }
                verify(exactly = 0) { outbox.save(any()) }
            }

            it("자동 요청이 이미 있으면 발행 이벤트도 없다") {
                every { requests.findLatestPrimaryByNoteId(NOTE_ID) } returns
                    mockk()

                handler.automatic(USER_ID, NOTE_ID, REQUEST_ID, MeetingAnalysisStage.LEGACY) shouldBe false

                verify(exactly = 0) { outbox.save(any()) }
            }
        }

        describe("요청 B 의 두 영역이 모두 실패하면") {
            it("관계만 반복하지 않고 담당도 포함한 요청 B 를 다시 보관한다") {
                every { flow.flow(NOTE_ID) } returns MeetingAnalysisFlow(
                    MeetingAnalysisFlowStatus.REVIEWABLE,
                    listOf(
                        MeetingAnalysisFlow.Region(
                            MeetingAnalysisRegion.ITEM_ENRICHMENT,
                            MeetingAnalysisRegionState.FAILED,
                        ),
                    ),
                )
                every { flow.relationsRetryable(NOTE_ID) } returns true
                every { diarizations.jobStatus(NOTE_ID) } returns mockk {
                    every { outcome } returns DiarizationOutcome.SUCCEEDED
                }
                every { requests.findLatestPrimaryByNoteId(NOTE_ID) } returns
                    MeetingAnalysisRequest.create(
                        "0HZX2K7M9Q4AA",
                        NOTE_ID,
                        USER_ID,
                        "{}",
                        MeetingAnalysisStage.SUMMARY_FIRST.regions,
                    )
                val request = slot<MeetingAnalysisRequest>()
                every { requests.save(capture(request)) } answers { firstArg() }

                handler.retryable(USER_ID, NOTE_ID, REQUEST_ID)

                request.captured.requestedRegions shouldBe listOf(
                    MeetingAnalysisRegion.RELATIONS,
                    MeetingAnalysisRegion.ITEM_ENRICHMENT,
                )
            }
        }

        describe("요청 B 는") {
            it("판 2 요청 A 가 있고 요청 B 가 없을 때만 보관한다") {
                every { requests.findLatestPrimaryByNoteId(NOTE_ID) } returns
                    MeetingAnalysisRequest.create(
                        "0HZX2K7M9Q4AA",
                        NOTE_ID,
                        USER_ID,
                        "{}",
                        MeetingAnalysisStage.SUMMARY_FIRST.regions,
                    )

                handler.automatic(USER_ID, NOTE_ID, REQUEST_ID, MeetingAnalysisStage.ITEM_ENRICHMENT) shouldBe true

                every { requests.findLatestByNoteIdRequesting(NOTE_ID, MeetingAnalysisRegion.ITEM_ENRICHMENT) } returns
                    MeetingAnalysisRequest.create(
                        REQUEST_ID,
                        NOTE_ID,
                        USER_ID,
                        "{}",
                        MeetingAnalysisStage.ITEM_ENRICHMENT.regions,
                    )
                handler.automatic(USER_ID, NOTE_ID, REQUEST_ID, MeetingAnalysisStage.ITEM_ENRICHMENT) shouldBe false
            }

            it("요청 A 가 옛 요청이면 보관하지 않는다") {
                every { requests.findLatestPrimaryByNoteId(NOTE_ID) } returns
                    MeetingAnalysisRequest.create("0HZX2K7M9Q4AA", NOTE_ID, USER_ID, "{}")

                handler.automatic(USER_ID, NOTE_ID, REQUEST_ID, MeetingAnalysisStage.ITEM_ENRICHMENT) shouldBe false
                verify(exactly = 0) { outbox.save(any()) }
            }
        }
    })
