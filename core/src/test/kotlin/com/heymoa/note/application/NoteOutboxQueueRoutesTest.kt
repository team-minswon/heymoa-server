package com.heymoa.note.application

import com.heymoa.note.domain.NoteOutboxEvent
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

class NoteOutboxQueueRoutesTest :
    DescribeSpec({
        describe("노트 삭제 알림을 발행하면") {
            it("ai 큐로 페이로드를 그대로 보낸다") {
                val producer = mockk<MessageProducer>()
                val sent = slot<ProduceMessageCommand>()
                every { producer.send(capture(sent)) } just Runs
                val payload = mapOf("noteId" to "0HZX2K7M9Q4AB", "analysisRequestIds" to listOf("0HZX2K7M9Q4AC"))
                val event = mockk<OutboxEvent> {
                    every { id } returns 7L
                    every { eventType } returns NoteOutboxEvent.NOTE_DELETED.name
                    every { aggregateId } returns "0HZX2K7M9Q4AB"
                    every { groupKey } returns null
                    every { this@mockk.payload } returns payload
                }

                NoteOutboxQueueRoutes(producer).dispatchers.single { it.eventType == event.eventType }.dispatch(event)

                sent.captured.destination shouldBe Destination.AI
                sent.captured.message.payload shouldBe payload
            }
        }
    })
