package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.analysis.infra.MeetingAnalysisLifecycleLog
import com.heymoa.analysis.infra.ai.MeetingAnalysisPayloadFactory
import com.heymoa.note.application.NoteRepository
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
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
        val flow = mockk<ReadMeetingAnalysisFlowHandler>()
        val saved = slot<OutboxEvent>()

        val handler = CaptureMeetingAnalysisRequestHandler(
            mockk<ReadMeetingAnalysisSourceHandler> { every { this@mockk(USER_ID, NOTE_ID) } returns mockk() },
            requests,
            mockk<MeetingAnalysisPayloadFactory> { every { create(REQUEST_ID, any(), USER_ID) } returns """{"b":1}""" },
            mockk<MeetingAnalysisLifecycleLog>(relaxed = true),
            notes,
            flow,
            outbox,
            mockk<PublishMeetingAnalysisChangedHandler>(relaxed = true),
            Clock.fixed(NOW, ZoneOffset.UTC),
        )

        beforeTest {
            clearMocks(requests, outbox, notes, flow, answers = false)
            saved.clear()
            every { outbox.save(capture(saved)) } answers { firstArg() }
            every { notes.findByIdForUpdate(NOTE_ID) } returns mockk()
            every { requests.findLatestByNoteId(NOTE_ID) } returns null
        }

        describe("요청 행을 보관하면") {
            it("자동 요청은 같은 자리에서 식별자만 담은 발행 이벤트를 쓴다") {
                handler.automatic(USER_ID, NOTE_ID, REQUEST_ID) shouldBe true

                saved.captured.eventType shouldBe "MEETING_ANALYSIS_REQUESTED"
                saved.captured.aggregateId shouldBe REQUEST_ID
                saved.captured.payload shouldBe mapOf(
                    "requestId" to REQUEST_ID,
                    "noteId" to NOTE_ID,
                    "requestedAt" to "2026-09-29T01:02:03Z",
                )
            }

            it("요청 시각은 오프셋이 붙은 ISO-8601 이다") {
                handler.automatic(USER_ID, NOTE_ID, REQUEST_ID)

                // ai 는 오프셋 없는 시각(LocalDateTime 모양)을 거절한다
                val requestedAt = saved.captured.payload["requestedAt"] as String
                requestedAt shouldBe "2026-09-29T01:02:03Z"
                OffsetDateTime.parse(requestedAt).toInstant() shouldBe NOW
            }

            it("재요청도 발행 이벤트를 쓴다") {
                every { flow(NOTE_ID) } returns MeetingAnalysisFlowStatus.ANALYSIS_FAILED

                handler.retryable(USER_ID, NOTE_ID, REQUEST_ID)

                saved.captured.aggregateId shouldBe REQUEST_ID
            }
        }

        describe("보관하지 않으면") {
            it("재요청이 거절되면 발행 이벤트도 없다") {
                every { flow(NOTE_ID) } returns MeetingAnalysisFlowStatus.REVIEWABLE

                shouldThrow<MeetingAnalysisRequestConflictException> { handler.retryable(USER_ID, NOTE_ID, REQUEST_ID) }

                verify(exactly = 0) { outbox.save(any()) }
            }

            it("자동 요청이 이미 있으면 발행 이벤트도 없다") {
                every { requests.findLatestByNoteId(NOTE_ID) } returns mockk()

                handler.automatic(USER_ID, NOTE_ID, REQUEST_ID) shouldBe false

                verify(exactly = 0) { outbox.save(any()) }
            }
        }
    })
