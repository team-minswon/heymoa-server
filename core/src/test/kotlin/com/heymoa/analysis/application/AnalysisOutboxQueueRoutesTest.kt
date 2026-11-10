package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisOutboxEvent
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot

class AnalysisOutboxQueueRoutesTest :
    DescribeSpec({
        describe("회의 분석 요청을 발행하면") {
            it("analysis 큐로 식별자 봉투를 그대로 보낸다") {
                val producer = mockk<MessageProducer>()
                val sent = slot<ProduceMessageCommand>()
                every { producer.send(capture(sent)) } just Runs
                val payload = mapOf(
                    "requestId" to "0HZX2K7M9Q4AC",
                    "noteId" to "0HZX2K7M9Q4AB",
                    "requestedAt" to "2026-09-29T00:00:00Z",
                )
                val event = mockk<OutboxEvent> {
                    every { id } returns 7L
                    every { eventType } returns MeetingAnalysisOutboxEvent.MEETING_ANALYSIS_REQUESTED.name
                    every { aggregateId } returns "0HZX2K7M9Q4AC"
                    every { groupKey } returns null
                    every { this@mockk.payload } returns payload
                }

                AnalysisOutboxQueueRoutes(producer).dispatchers.single {
                    it.eventType == event.eventType
                }.dispatch(event)

                sent.captured.destination shouldBe Destination.ANALYSIS
                sent.captured.message.eventId shouldBe 7L
                sent.captured.message.eventType shouldBe "MEETING_ANALYSIS_REQUESTED"
                sent.captured.message.aggregateId shouldBe "0HZX2K7M9Q4AC"
                sent.captured.message.payload shouldBe payload
            }
        }
    })
