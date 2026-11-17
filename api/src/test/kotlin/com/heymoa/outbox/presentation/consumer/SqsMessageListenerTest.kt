package com.heymoa.outbox.presentation.consumer

import ch.qos.logback.classic.Level
import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.outbox.application.exception.UnknownEventTypeException
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.support.log.LogCapture
import io.awspring.cloud.sqs.annotation.SqsListener
import io.awspring.cloud.sqs.listener.SqsContainerOptions
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.slf4j.MDC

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

                shouldThrow<UnknownEventTypeException> { listener.outbound(message("알-수-없는-것")) }
            }

            it("다른 큐의 소비자는 안 쓴다") {
                val other = Recording(Destination.AI, "MEMBER_INVITED")
                val listener = SqsMessageListener(listOf(other))

                shouldThrow<UnknownEventTypeException> { listener.outbound(message("MEMBER_INVITED")) }
                other.seen shouldBe emptyList()
            }
        }

        describe("소비가 실패하면") {
            fun failing(failure: RuntimeException) = SqsMessageListener(
                listOf(
                    object : MessageConsumer {
                        override val destination = Destination.OUTBOUND
                        override val eventType = "MEMBER_INVITED"

                        override fun consume(message: OutboxMessage): Unit = throw failure
                    },
                ),
            )

            it("메일 거절은 발송자가 남겼으니 줄을 더 남기지 않고 다시 던진다") {
                LogCapture(SqsMessageListener::class).use { logs ->
                    shouldThrow<EmailRejectedException> {
                        failing(EmailRejectedException("MessageRejected", false)).outbound(message("MEMBER_INVITED"))
                    }

                    logs.messages() shouldBe emptyList()
                }
            }

            it("예상 못 한 실패는 ERROR 한 줄을 남기고 다시 던진다") {
                LogCapture(SqsMessageListener::class).use { logs ->
                    shouldThrow<IllegalStateException> {
                        failing(IllegalStateException("버그")).outbound(message("MEMBER_INVITED"))
                    }

                    logs.lines("큐 메시지 처리 실패", Level.ERROR).size shouldBe 1
                }
            }
        }

        describe("로그 문맥은") {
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

            it("동시 메시지를 풀보다 훨씬 적게 받는다") {
                val concurrent = outboundListener().maxConcurrentMessages.toInt()

                concurrent shouldBeLessThan 5
            }

            // 판정은 spring-cloud-aws 의 `AbstractContainerOptions` 생성자 단언이 합니다. 부등호를 여기서 다시 쓰지 않습니다.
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
