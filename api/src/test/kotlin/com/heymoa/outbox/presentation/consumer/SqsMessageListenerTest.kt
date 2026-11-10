package com.heymoa.outbox.presentation.consumer

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.outbox.application.exception.UnknownEventTypeException
import com.heymoa.shared.application.LogContext
import io.awspring.cloud.sqs.annotation.SqsListener
import io.awspring.cloud.sqs.listener.SqsContainerOptions
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.slf4j.MDC

/**
 * 소비자를 고르는 분기만 본다. **컨테이너가 필요 없는 층이다** -- 폴링·삭제·재배달은
 * 프레임워크가 들고 [com.heymoa.outbox.infra.sqs.SqsRoundTripIT] 가 실제 소켓으로 확인한다.
 */
class SqsMessageListenerTest :
    DescribeSpec({
        fun message(eventType: String) = OutboxMessage(
            eventId = 1,
            eventType = eventType,
            aggregateId = "0HZX2K7M9Q4AA",
            payload = mapOf("invitationId" to "0HZX2K7M9Q4AB"),
        )

        class Recording(override val destination: String, override val eventType: String) : MessageConsumer {
            val seen = mutableListOf<OutboxMessage>()

            override fun consume(message: OutboxMessage) {
                seen += message
            }
        }

        describe("봉투를 받으면") {
            it("같은 큐·같은 종류의 소비자에게 넘긴다") {
                val consumer = Recording(Destination.OUTBOUND, "MEMBER_INVITED")
                val listener = SqsMessageListener(listOf(consumer))

                listener.outbound(message("MEMBER_INVITED"))

                consumer.seen.single().eventType shouldBe "MEMBER_INVITED"
            }

            it("모르는 종류는 삼키지 않고 던진다") {
                val listener = SqsMessageListener(listOf(Recording(Destination.OUTBOUND, "MEMBER_INVITED")))

                // 삼키면 조용히 지워진다. 던져야 재배달되고 끝내 DLQ 로 간다
                shouldThrow<UnknownEventTypeException> { listener.outbound(message("알-수-없는-것")) }
            }

            it("다른 큐의 소비자는 안 쓴다") {
                val other = Recording(Destination.AI, "MEMBER_INVITED")
                val listener = SqsMessageListener(listOf(other))

                shouldThrow<UnknownEventTypeException> { listener.outbound(message("MEMBER_INVITED")) }
                other.seen shouldBe emptyList()
            }
        }

        describe("로그 문맥은") {
            // 리스너 스레드는 재사용된다. 처리 동안만 대상 노트를 싣고, 끝나면 다음 메시지로 새지 않게 지운다
            it("봉투의 noteId·workspaceId 를 처리 동안만 MDC 에 싣는다") {
                var seen: Map<String, String?> = emptyMap()
                val consumer = object : MessageConsumer {
                    override val destination = Destination.OUTBOUND
                    override val eventType = "PAUSED_MEETING_REMINDER"

                    override fun consume(message: OutboxMessage) {
                        seen = listOf(LogContext.NOTE_ID, LogContext.WORKSPACE_ID).associateWith { MDC.get(it) }
                    }
                }
                val envelope = message("PAUSED_MEETING_REMINDER")
                    .copy(payload = mapOf("noteId" to "0NOTE00000001", "workspaceId" to "0WS0000000001"))

                SqsMessageListener(listOf(consumer)).outbound(envelope)

                seen shouldBe mapOf(LogContext.NOTE_ID to "0NOTE00000001", LogContext.WORKSPACE_ID to "0WS0000000001")
                MDC.get(LogContext.NOTE_ID).shouldBeNull()
                MDC.get(LogContext.WORKSPACE_ID).shouldBeNull()
            }
        }

        describe("리스너 컨테이너는") {
            fun outboundListener() = SqsMessageListener::class.java
                .getMethod("outbound", OutboxMessage::class.java)
                .getAnnotation(SqsListener::class.java)

            // 소비자가 행 잠금과 Hikari 커넥션을 SES 왕복 내내 쥔다. 기본 동시성 10 = 풀 10 이라
            // 메시지가 몰리면 큐 하나가 DB 를 통째로 비운다
            it("동시 메시지를 풀보다 훨씬 적게 받는다") {
                val concurrent = outboundListener().maxConcurrentMessages.toInt()

                // 풀은 기본 10 이다 (application.yml 은 크기를 안 건드린다). 그 절반도 안 되게 둔다
                concurrent shouldBeLessThan 5
            }

            // **선언한 값으로 컨테이너 옵션이 실제로 조립되는지를 본다.** 판정은 우리가 아니라
            // spring-cloud-aws 가 한다 -- `AbstractContainerOptions` 생성자가 `maxMessagesPerPoll
            // <= maxConcurrentMessages` 를 포함해 단언 열 개를 들고 있다. 우리가 부등호를 다시
            // 쓰면 라이브러리가 규칙을 바꾸거나 단언을 더할 때 이 검사만 초록으로 남는다.
            //
            // 이 자리가 필요한 이유는 **애너테이션이 어느 컨텍스트도 안 지나기 때문**이다.
            // 검사 프로필이 `aws.sqs.listener.enabled: false` 라 빈 자체가 안 만들어지고,
            // [com.heymoa.outbox.infra.sqs.SqsRoundTripIT] 는 컨테이너를 손으로 조립한다.
            // 그래서 APP-668 의 `maxConcurrentMessages = 2` 가 전부 초록인 채로 운영 기동을
            // 죽였다 (APP-670). 소켓도 컨텍스트도 없이 밀리초에 끝난다.
            it("선언한 값으로 컨테이너 옵션이 조립된다") {
                val annotation = outboundListener()

                SqsContainerOptions.builder()
                    .maxConcurrentMessages(annotation.maxConcurrentMessages.toInt())
                    .maxMessagesPerPoll(annotation.maxMessagesPerPoll.toInt())
                    .build()
            }
        }

        describe("기동할 때") {
            it("같은 큐에 같은 종류의 소비자가 둘이면 터뜨린다") {
                // 조용히 하나가 버려지면 그 이벤트가 영영 안 처리된다
                shouldThrow<IllegalArgumentException> {
                    SqsMessageListener(
                        listOf(
                            Recording(Destination.OUTBOUND, "MEMBER_INVITED"),
                            Recording(Destination.OUTBOUND, "MEMBER_INVITED"),
                        ),
                    )
                }
            }
        }
    })
