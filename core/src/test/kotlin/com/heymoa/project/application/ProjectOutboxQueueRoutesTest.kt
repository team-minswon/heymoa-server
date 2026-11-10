package com.heymoa.project.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.project.domain.ProjectAnalysisOutboxEvent
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot

class ProjectOutboxQueueRoutesTest :
    DescribeSpec({
        describe("회의 승인 사건을 발행하면") {
            it("ai 큐로 식별자 봉투를 그대로 보낸다") {
                val producer = mockk<MessageProducer>()
                val sent = slot<ProduceMessageCommand>()
                every { producer.send(capture(sent)) } just Runs
                val payload = mapOf(
                    "projectId" to "0HZX2K7M9Q4AC",
                    "workspaceId" to "0HZX2K7M9Q4AE",
                    "noteId" to "0HZX2K7M9Q4AF",
                    "approvalVersion" to 3L,
                    "approvedBy" to "0HZX2K7M9Q4AG",
                    "approvedAt" to "2026-10-01T00:00:00Z",
                )
                val event = mockk<OutboxEvent> {
                    every { id } returns 7L
                    every { eventType } returns ProjectAnalysisOutboxEvent.MEETING_REVIEW_APPROVED.name
                    every { aggregateId } returns "0HZX2K7M9Q4AC"
                    every { groupKey } returns null
                    every { this@mockk.payload } returns payload
                }

                ProjectOutboxQueueRoutes(producer).dispatchers.single {
                    it.eventType == event.eventType
                }.dispatch(event)

                sent.captured.destination shouldBe Destination.AI
                sent.captured.groupKey shouldBe null
                sent.captured.message.eventId shouldBe 7L
                sent.captured.message.eventType shouldBe "MEETING_REVIEW_APPROVED"
                sent.captured.message.aggregateId shouldBe "0HZX2K7M9Q4AC"
                sent.captured.message.payload shouldBe payload
            }
        }
    })
