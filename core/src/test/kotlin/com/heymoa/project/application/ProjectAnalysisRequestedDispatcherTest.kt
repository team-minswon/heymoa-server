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

class ProjectAnalysisRequestedDispatcherTest :
    DescribeSpec({
        describe("프로젝트 분석 요청을 발행하면") {
            it("project-analysis 큐로 식별자 봉투를 그대로 보낸다") {
                val producer = mockk<MessageProducer>()
                val sent = slot<ProduceMessageCommand>()
                every { producer.send(capture(sent)) } just Runs
                val payload = mapOf(
                    "requestId" to "0HZX2K7M9Q4AC",
                    "projectId" to "0HZX2K7M9Q4AE",
                    "requestedAt" to "2026-10-01T00:00:00Z",
                )
                val event = mockk<OutboxEvent> {
                    every { id } returns 7L
                    every { eventType } returns ProjectAnalysisOutboxEvent.PROJECT_ANALYSIS_REQUESTED.name
                    every { aggregateId } returns "0HZX2K7M9Q4AC"
                    every { groupKey } returns null
                    every { this@mockk.payload } returns payload
                }

                ProjectAnalysisRequestedDispatcher(producer).dispatch(event)

                sent.captured.destination shouldBe Destination.PROJECT_ANALYSIS
                sent.captured.groupKey shouldBe null
                sent.captured.message.eventId shouldBe 7L
                sent.captured.message.eventType shouldBe "PROJECT_ANALYSIS_REQUESTED"
                sent.captured.message.aggregateId shouldBe "0HZX2K7M9Q4AC"
                sent.captured.message.payload shouldBe payload
            }
        }
    })
