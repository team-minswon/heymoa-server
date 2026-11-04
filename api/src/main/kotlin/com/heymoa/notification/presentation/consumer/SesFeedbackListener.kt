package com.heymoa.notification.presentation.consumer

import io.awspring.cloud.sqs.annotation.SqsListener
import io.awspring.cloud.sqs.listener.acknowledgement.Acknowledgement
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.net.IDN
import java.util.Locale

@Component
@ConditionalOnProperty("aws.sqs.ses-feedback.enabled", havingValue = "true")
class SesFeedbackListener(private val objectMapper: ObjectMapper) {
    private val log = LoggerFactory.getLogger(javaClass)

    @SqsListener(
        "\${aws.sqs.queues.ses-feedback}",
        acknowledgementMode = "MANUAL",
        maxConcurrentMessages = "2",
        maxMessagesPerPoll = "2",
    )
    fun receive(payload: String, acknowledgement: Acknowledgement) {
        // 원문·Jackson 예외를 프레임워크에 넘기지 않습니다. 실패는 ACK 없이 반환해 DLQ로 보냅니다.
        try {
            val event = objectMapper.readTree(payload)
            require(event.path("source").asString("") == "aws.ses")
            val kind = when (event.path("detail-type").asString("")) {
                "Email Sent" -> "SEND"
                "Email Delivered" -> "DELIVERY"
                "Email Bounced" -> "BOUNCE"
                "Email Complaint Received" -> "COMPLAINT"
                "Email Rejected" -> "REJECT"
                "Email Delivery Delayed" -> "DELIVERY_DELAY"
                "Email Rendering Failed" -> "RENDERING_FAILURE"
                else -> throw IllegalArgumentException()
            }
            val detail = event.path("detail")
            val messageId = detail.path("mail").path("messageId").asString("")
            require(messageId.matches(Regex("[0-9a-f-]{20,160}")))
            val bounce = detail.path("bounce")
            val bounceType = bounce.path("bounceType").asString("").allowed("Undetermined", "Permanent", "Transient")
            val bounceSubType = bounce.path("bounceSubType").asString("").allowed(
                "Undetermined", "General", "NoEmail", "Suppressed", "OnAccountSuppressionList",
                "MailboxFull", "MessageTooLarge", "ContentRejected", "AttachmentRejected",
            )
            val recipients = when (kind) {
                "BOUNCE" -> bounce.path("bouncedRecipients")
                "COMPLAINT" -> detail.path("complaint").path("complainedRecipients")
                "DELIVERY_DELAY" -> detail.path("deliveryDelay").path("delayedRecipients")
                else -> detail.path("mail").path("destination")
            }
            require(recipients.isArray && !recipients.isEmpty)
            val destinations = recipients.toList().map { recipient ->
                val address = if (recipient.isString) recipient else recipient.path("emailAddress")
                val domain = domain(address.asString(""))
                val status =
                    recipient.path("status").asString("").takeIf {
                        it.matches(Regex("[245]\\.[0-9]{1,3}\\.[0-9]{1,3}"))
                    }
                        ?: "UNKNOWN"
                domain to status
            }.distinct()
            val level = when (kind) {
                // 일시 반송(받는 쪽 사서함 가득 참 등)은 우리 발송 문제가 아니라 장애 알림에서 뺀다(APP-1504)
                "BOUNCE" -> if (bounceType == "Transient") Level.WARN else Level.ERROR

                "COMPLAINT", "REJECT", "RENDERING_FAILURE" -> Level.ERROR

                "DELIVERY_DELAY" -> Level.WARN

                else -> Level.INFO
            }
            destinations.forEach { (domain, status) ->
                log.atLevel(level).log(
                    "SES 전달 이벤트 수신: eventType={}, domain={}, bounceType={}, bounceSubType={}, statusCode={}, sesMessageId={}",
                    kind,
                    domain,
                    bounceType,
                    bounceSubType,
                    status,
                    messageId,
                )
            }
            acknowledgement.acknowledge()
        } catch (_: Exception) {
            log.error("SES 전달 이벤트 처리 실패: reason=INVALID_EVENT_OR_ACK_FAILURE")
        }
    }

    private fun String.allowed(vararg values: String): String = takeIf { it in values } ?: "UNKNOWN"

    private fun domain(address: String): String {
        val domain = runCatching {
            IDN.toASCII(address.substringAfterLast('@', "")).lowercase(Locale.ROOT)
        }.getOrDefault("")
        return domain.takeIf {
            it.length <= 253 && it.contains('.') && it.split('.').all { label ->
                label.matches(Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"))
            }
        } ?: "UNKNOWN"
    }
}
