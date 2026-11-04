package com.heymoa.notification.presentation.consumer

import ch.qos.logback.classic.Level
import com.heymoa.support.log.LogCapture
import io.awspring.cloud.sqs.listener.acknowledgement.Acknowledgement
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper

class SesFeedbackListenerTest {
    private val mapper = jacksonObjectMapper()
    private val listener = SesFeedbackListener(mapper)
    private val acknowledgement = mockk<Acknowledgement>(relaxed = true)
    private val messageId = "010c01a19eebd559-09ed89c9-9c88-404f-9e9a-c72045f7e37d-000000"

    @Test
    fun `정상 발송과 전달은 주소 없이 INFO로 남기고 삭제한다`() {
        LogCapture(SesFeedbackListener::class).use { capture ->
            listOf("Email Sent", "Email Delivered").forEach { listener.receive(event(it), acknowledgement) }

            val lines = capture.lines("SES 전달 이벤트 수신", Level.INFO)
            assertThat(lines).hasSize(2).allSatisfy {
                assertThat(it).contains("domain=example.com", "sesMessageId=$messageId")
                    .doesNotContain("private-person", "@", "private-body", "private-subject")
            }
            assertThat(capture.lines("SES 전달 이벤트 처리 실패")).isEmpty()
            verify(exactly = 2) { acknowledgement.acknowledge() }
        }
    }

    @Test
    fun `반송은 도메인과 유형과 상태 코드만 ERROR로 남긴다`() {
        LogCapture(SesFeedbackListener::class).use { capture ->
            listener.receive(event("Email Bounced", bounce()), acknowledgement)

            val line = capture.lines("SES 전달 이벤트 수신", Level.ERROR).single()
            assertThat(line).contains(
                "eventType=BOUNCE",
                "domain=example.com",
                "bounceType=Permanent",
                "bounceSubType=NoEmail",
                "statusCode=5.1.1",
                "sesMessageId=$messageId",
            ).doesNotContain("private-person", "@", "private-body", "private-subject", "private-diagnostic")
            verify(exactly = 1) { acknowledgement.acknowledge() }
        }
    }

    @Test
    fun `일시 반송은 장애가 아니라 WARN으로 남긴다`() {
        val transient = bounce().toMutableMap().apply {
            this["bounceType"] = "Transient"
            this["bounceSubType"] = "MailboxFull"
            this["bouncedRecipients"] = listOf(recipient("private-person@example.com", "4.4.7"))
        }
        LogCapture(SesFeedbackListener::class).use { capture ->
            listener.receive(event("Email Bounced", transient), acknowledgement)

            assertThat(capture.lines("SES 전달 이벤트 수신", Level.ERROR)).isEmpty()
            assertThat(capture.lines("SES 전달 이벤트 수신", Level.WARN).single())
                .contains("bounceType=Transient", "bounceSubType=MailboxFull", "statusCode=4.4.7")
            verify(exactly = 1) { acknowledgement.acknowledge() }
        }
    }

    @Test
    fun `여러 수신자는 도메인과 상태 별로 기록하고 같은 값은 묶는다`() {
        val bounce = bounce().toMutableMap().apply {
            this["bouncedRecipients"] = listOf(
                recipient("first@EXAMPLE.COM"),
                recipient("second@example.com"),
                recipient("third@other.example"),
            )
        }
        LogCapture(SesFeedbackListener::class).use { capture ->
            listener.receive(event("Email Bounced", bounce), acknowledgement)

            assertThat(capture.lines("SES 전달 이벤트 수신", Level.ERROR)).hasSize(2)
                .anyMatch { it.contains("domain=example.com") }
                .anyMatch { it.contains("domain=other.example") }
            verify(exactly = 1) { acknowledgement.acknowledge() }
        }
    }

    @Test
    fun `컴플레인과 지연과 거절과 렌더링 실패의 레벨을 구분한다`() {
        val events = listOf(
            event(
                "Email Complaint Received",
                extra = mapOf(
                    "complaint" to mapOf("complainedRecipients" to listOf(recipient("private-person@example.com"))),
                ),
            ),
            event(
                "Email Delivery Delayed",
                extra = mapOf(
                    "deliveryDelay" to mapOf("delayedRecipients" to listOf(recipient("private-person@example.com"))),
                ),
            ),
            event("Email Rejected"),
            event("Email Rendering Failed", extra = mapOf("failure" to mapOf("errorMessage" to "private-body"))),
        )
        LogCapture(SesFeedbackListener::class).use { capture ->
            events.forEach { listener.receive(it, acknowledgement) }

            assertThat(capture.lines("SES 전달 이벤트 수신", Level.ERROR)).hasSize(3)
            assertThat(capture.lines("SES 전달 이벤트 수신", Level.WARN)).hasSize(1)
            assertThat(
                capture.lines("SES 전달 이벤트 수신").joinToString(),
            ).doesNotContain("private-person", "private-body", "@")
            verify(exactly = 4) { acknowledgement.acknowledge() }
        }
    }

    @Test
    fun `중복 전달은 같은 발송 ID로 다시 기록하고 상태 변경 없이 삭제한다`() {
        LogCapture(SesFeedbackListener::class).use { capture ->
            repeat(2) { listener.receive(event("Email Bounced", bounce()), acknowledgement) }

            val lines = capture.lines("SES 전달 이벤트 수신")
            assertThat(lines).hasSize(2)
            assertThat(lines.distinct()).hasSize(1)
            verify(exactly = 2) { acknowledgement.acknowledge() }
        }
    }

    @Test
    fun `비정상 원문과 지원하지 않는 이벤트는 내용 없이 오류를 남기고 삭제하지 않는다`() {
        val invalid = listOf(
            "{\"private-person@example.com\": \"private-body",
            "null",
            "[]",
            "{}",
            event("Email Clicked"),
            event("Email Bounced", mapOf("bouncedRecipients" to emptyList<Any>())),
            event("Email Sent").replace(messageId, "private-person@example.com"),
        )
        LogCapture(SesFeedbackListener::class).use { capture ->
            invalid.forEach { listener.receive(it, acknowledgement) }

            assertThat(capture.lines("SES 전달 이벤트 처리 실패", Level.ERROR)).hasSize(invalid.size)
                .allMatch { it == "SES 전달 이벤트 처리 실패: reason=INVALID_EVENT_OR_ACK_FAILURE" }
            assertThat(capture.lines("SES 전달 이벤트 수신")).isEmpty()
            verify(exactly = 0) { acknowledgement.acknowledge() }
        }
    }

    @Test
    fun `허용 목록 밖의 유형과 상태와 잘못된 도메인은 원문 없이 UNKNOWN으로 남긴다`() {
        val bounce = mapOf(
            "bounceType" to "private-person@example.com",
            "bounceSubType" to "private-subject",
            "bouncedRecipients" to
                listOf(
                    mapOf(
                        "emailAddress" to "private-person@example.com\nprivate-body",
                        "status" to "private-diagnostic",
                    ),
                ),
        )
        LogCapture(SesFeedbackListener::class).use { capture ->
            listener.receive(event("Email Bounced", bounce), acknowledgement)

            val line = capture.lines("SES 전달 이벤트 수신").single()
            assertThat(
                line,
            ).contains("domain=UNKNOWN", "bounceType=UNKNOWN", "bounceSubType=UNKNOWN", "statusCode=UNKNOWN")
                .doesNotContain("private-", "@", "\n")
            verify(exactly = 1) { acknowledgement.acknowledge() }
        }
    }

    @Test
    fun `삭제 실패도 예외에 담긴 원문을 프레임워크로 넘기지 않는다`() {
        every { acknowledgement.acknowledge() } throws IllegalStateException("private-person@example.com private-body")
        LogCapture(SesFeedbackListener::class).use { capture ->
            listener.receive(event("Email Sent"), acknowledgement)

            assertThat(capture.lines("SES 전달 이벤트 처리 실패", Level.ERROR)).singleElement()
                .isEqualTo("SES 전달 이벤트 처리 실패: reason=INVALID_EVENT_OR_ACK_FAILURE")
        }
    }

    private fun recipient(address: String, status: String = "5.1.1") = mapOf(
        "emailAddress" to address,
        "status" to status,
        "diagnosticCode" to "private-diagnostic",
    )

    private fun bounce(): Map<String, Any> = mapOf(
        "bounceType" to "Permanent",
        "bounceSubType" to "NoEmail",
        "bouncedRecipients" to listOf(recipient("private-person@example.com")),
    )

    private fun event(
        kind: String,
        bounce: Map<String, Any> = emptyMap(),
        extra: Map<String, Any> = emptyMap(),
    ): String = mapper.writeValueAsString(
        mapOf(
            "source" to "aws.ses",
            "detail-type" to kind,
            "detail" to mapOf(
                "mail" to mapOf(
                    "messageId" to messageId,
                    "source" to "private-sender@example.com",
                    "destination" to listOf("private-person@example.com"),
                    "headers" to listOf(mapOf("name" to "Subject", "value" to "private-subject")),
                    "body" to "private-body",
                ),
                "bounce" to bounce,
            ) + extra,
        ),
    )
}
