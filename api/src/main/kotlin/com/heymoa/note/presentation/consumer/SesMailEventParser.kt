package com.heymoa.note.presentation.consumer

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.note.application.NoteShareEmail
import com.heymoa.note.application.dto.NoteShareMailEventCommand
import com.heymoa.note.domain.NoteShareMailRecipientStatus
import com.heymoa.shared.domain.MailKind
import tools.jackson.core.JacksonException
import tools.jackson.databind.json.JsonMapper
import java.time.Instant

/**
 * SES 구성 세트가 SNS → SQS 로 보낸 이벤트 본문 하나를 [NoteShareMailEventCommand] 로 옮깁니다. 공유 메일 태그가 없거나 상태에
 * 쓰지 않는 이벤트(열람·클릭)는 null 입니다.
 *
 * SNS 구독의 원문 전달(raw message delivery)을 켜면 본문이 SES 이벤트 JSON 그대로이고, 끄면 SNS 봉투(`Type: Notification`)의
 * `Message` 안에 문자열로 들어 있습니다. 둘 다 받습니다.
 *
 * 형식은 SES 문서의 이벤트 게시 내용이고 [SesEvent] 가 그 중 쓰는 칸만 받습니다. 주소가 담긴 칸(`mail.destination`,
 * `bounce.bouncedRecipients`)은 DTO 에 두지 않아 읽지도 않습니다.
 */
class SesMailEventParser(private val mapper: JsonMapper) {
    /** JSON 이 아니거나 접수 시각(`mail.timestamp`)이 없으면 [IllegalArgumentException] 입니다. 다시 받아도 같으니 부르는 쪽이 버립니다. */
    fun parse(body: String): NoteShareMailEventCommand? {
        val envelope = read<SnsEnvelope>(body)
        val event = read<SesEvent>(if (envelope.type == "Notification") requireNotNull(envelope.message) else body)
        val mail = requireNotNull(event.mail) { "SES 이벤트에 mail 이 없습니다." }
        if (mail.tag(NoteShareEmail.TAG_KIND) != MailKind.NOTE_SHARE.name) return null

        val sentAt = requireNotNull(mail.timestamp) { "SES 이벤트에 mail.timestamp 가 없습니다." }
        val outcome = when (event.eventType ?: event.notificationType) {
            "Send" -> Outcome(NoteShareMailRecipientStatus.ACCEPTED, null, sentAt)

            "Delivery" -> Outcome(NoteShareMailRecipientStatus.DELIVERED, null, event.delivery?.timestamp)

            "DeliveryDelay" -> Outcome(
                NoteShareMailRecipientStatus.DELAYED,
                event.deliveryDelay?.delayType,
                event.deliveryDelay?.timestamp,
            )

            "Bounce" -> {
                val bounce = event.bounce
                val status = if (bounce?.bounceType == "Permanent") {
                    NoteShareMailRecipientStatus.BOUNCED
                } else {
                    NoteShareMailRecipientStatus.SOFT_BOUNCED
                }
                Outcome(status, "${bounce?.bounceType}/${bounce?.bounceSubType}", bounce?.timestamp)
            }

            "Complaint" -> Outcome(
                NoteShareMailRecipientStatus.COMPLAINED,
                event.complaint?.complaintFeedbackType,
                event.complaint?.timestamp,
            )

            "Reject" -> Outcome(NoteShareMailRecipientStatus.FAILED, "Reject/${event.reject?.reason}", sentAt)

            "RenderingFailure" -> Outcome(NoteShareMailRecipientStatus.FAILED, "RenderingFailure", sentAt)

            else -> return null
        }
        return NoteShareMailEventCommand(
            recipientId = mail.tag(NoteShareEmail.TAG_RECIPIENT_ID),
            messageId = mail.messageId,
            status = outcome.status,
            reason = outcome.reason,
            occurredAt = outcome.at ?: sentAt,
        )
    }

    private inline fun <reified T> read(json: String): T = try {
        mapper.readValue(json, T::class.java)
    } catch (e: JacksonException) {
        throw IllegalArgumentException("SES 이벤트를 읽을 수 없습니다.", e)
    }

    private data class Outcome(val status: NoteShareMailRecipientStatus, val reason: String?, val at: Instant?)

    /** SNS 봉투입니다. 원문 전달이면 이 칸들이 없어 [type] 이 null 입니다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class SnsEnvelope(
        @JsonProperty("Type") val type: String? = null,
        @JsonProperty("Message") val message: String? = null,
    )

    /** 구성 세트 이벤트는 `eventType`, 자격 증명 알림은 `notificationType` 에 종류를 싣습니다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class SesEvent(
        val eventType: String? = null,
        val notificationType: String? = null,
        val mail: Mail? = null,
        val delivery: Timed? = null,
        val deliveryDelay: DeliveryDelay? = null,
        val bounce: Bounce? = null,
        val complaint: Complaint? = null,
        val reject: Reject? = null,
    )

    /** 태그는 이름 → 값 목록입니다. 첫 값을 씁니다. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Mail(
        val timestamp: Instant? = null,
        val messageId: String? = null,
        val tags: Map<String, List<String>> = emptyMap(),
    ) {
        fun tag(name: String): String? = tags[name]?.firstOrNull()
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Timed(val timestamp: Instant? = null)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class DeliveryDelay(val delayType: String? = null, val timestamp: Instant? = null)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Bounce(
        val bounceType: String? = null,
        val bounceSubType: String? = null,
        val timestamp: Instant? = null,
    )

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Complaint(val complaintFeedbackType: String? = null, val timestamp: Instant? = null)

    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class Reject(val reason: String? = null)
}
