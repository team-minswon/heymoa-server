package com.heymoa.outbox.presentation.consumer

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.outbox.application.exception.UnknownEventTypeException
import io.awspring.cloud.sqs.annotation.SqsListener
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe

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
                val media = Recording(Destination.MEDIA, "MEMBER_INVITED")
                val listener = SqsMessageListener(listOf(media))

                shouldThrow<UnknownEventTypeException> { listener.outbound(message("MEMBER_INVITED")) }
                media.seen shouldBe emptyList()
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

            // **동시성만 줄이면 기동이 죽는다.** spring-cloud-aws 가 두 값의 관계를 기동에서 검증하고,
            // `maxMessagesPerPoll` 기본값은 10 이다. 값 하나만 고치면 이 검사가 빨개진다 (APP-670).
            it("폴링 상한이 동시 상한을 넘지 않는다") {
                val annotation = outboundListener()

                annotation.maxMessagesPerPoll.toInt() shouldBeLessThanOrEqual
                    annotation.maxConcurrentMessages.toInt()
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
