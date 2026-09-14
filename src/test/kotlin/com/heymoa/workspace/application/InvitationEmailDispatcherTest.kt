package com.heymoa.workspace.application

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.workspace.domain.WorkspaceOutboxEvent
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot

/**
 * 디스패처가 **무엇을 어디로** 보내는지만 본다. 보낸 뒤의 일은 [InvitationEmailConsumerIT] 가
 * 본다 -- 둘 사이는 큐이고 이 검사는 그것을 안 건넌다.
 */
class InvitationEmailDispatcherTest :
    DescribeSpec({
        describe("아웃박스 행을 발행하면") {
            it("논리 큐 이름과 봉투 넷을 실어 보낸다") {
                val producer = mockk<MessageProducer>()
                val sent = slot<ProduceMessageCommand>()
                every { producer.send(capture(sent)) } just Runs
                val event = mockk<OutboxEvent> {
                    every { id } returns 42L
                    every { eventType } returns WorkspaceOutboxEvent.MEMBER_INVITED.name
                    every { aggregateId } returns "0HZX2K7M9Q4AA"
                    every { groupKey } returns "0HZX2K7M9Q4WS"
                    every { payload } returns mapOf("invitationId" to "0HZX2K7M9Q4AA")
                }

                InvitationEmailDispatcher(producer).dispatch(event)

                // **큐 이름이 아니라 논리 이름이다.** 실제 이름은 설정이 소유한다
                sent.captured.destination shouldBe Destination.OUTBOUND
                sent.captured.groupKey shouldBe "0HZX2K7M9Q4WS"
                sent.captured.message.eventId shouldBe 42L
                sent.captured.message.aggregateId shouldBe "0HZX2K7M9Q4AA"
            }

            it("SES 예외 판정을 더는 들지 않는다") {
                // 이 자리가 보는 것은 이제 SQS 발행 실패이고 대개 일시적이다.
                // SES 의 영구 실패는 재배달 상한을 넘겨 DLQ 가 든다
                InvitationEmailDispatcher(mockk()).isRetryable(IllegalStateException()) shouldBe true
            }
        }
    })
