package com.heymoa.note.presentation.consumer

import com.heymoa.note.domain.NoteShareMailRecipientStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.time.Instant

/** SES 문서의 이벤트 게시 예시 모양을 줄여 씁니다. 주소가 든 칸은 읽지 않으므로 넣어 둡니다. */
class SesMailEventParserTest {
    private val mapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()
    private val parser = SesMailEventParser(mapper)

    @Test
    fun `전달 이벤트는 수신자 태그와 메시지 id 로 전달됨이 된다`() {
        val command = parser.parse(event("Delivery", """, "delivery": {"timestamp": "2026-10-16T00:00:05.000Z"}"""))!!

        assertThat(command.recipientId).isEqualTo("0K9GVJT2C4Q23")
        assertThat(command.messageId).isEqualTo("0102018f-ses-1")
        assertThat(command.status).isEqualTo(NoteShareMailRecipientStatus.DELIVERED)
        assertThat(command.occurredAt).isEqualTo(Instant.parse("2026-10-16T00:00:05Z"))
    }

    @Test
    fun `영구 반송은 반송 일시 반송은 일시 반송이고 사유에 종류를 남기며 주소는 싣지 않는다`() {
        val permanent = parser.parse(
            event(
                "Bounce",
                """, "bounce": {"bounceType": "Permanent", "bounceSubType": "OnAccountSuppressionList",
                   "timestamp": "2026-10-16T00:00:03.000Z",
                   "bouncedRecipients": [{"emailAddress": "partner@example.com"}]}""",
            ),
        )!!
        val transient = parser.parse(
            event("Bounce", """, "bounce": {"bounceType": "Transient", "bounceSubType": "MailboxFull"}"""),
        )!!

        assertThat(permanent.status).isEqualTo(NoteShareMailRecipientStatus.BOUNCED)
        assertThat(permanent.reason).isEqualTo("Permanent/OnAccountSuppressionList")
        assertThat(transient.status).isEqualTo(NoteShareMailRecipientStatus.SOFT_BOUNCED)
        assertThat(transient.reason).isEqualTo("Transient/MailboxFull")
        // 종류별 시각이 없으면 접수 시각입니다
        assertThat(transient.occurredAt).isEqualTo(Instant.parse("2026-10-16T00:00:00Z"))
    }

    @Test
    fun `접수 지연 신고 거절을 상태로 옮긴다`() {
        assertThat(parser.parse(event("Send"))!!.status).isEqualTo(NoteShareMailRecipientStatus.ACCEPTED)
        assertThat(parser.parse(event("DeliveryDelay", """, "deliveryDelay": {"delayType": "MailboxFull"}"""))!!.status)
            .isEqualTo(NoteShareMailRecipientStatus.DELAYED)
        assertThat(parser.parse(event("Complaint", """, "complaint": {"complaintFeedbackType": "abuse"}"""))!!.status)
            .isEqualTo(NoteShareMailRecipientStatus.COMPLAINED)
        val reject = parser.parse(event("Reject", """, "reject": {"reason": "Bad content"}"""))!!
        assertThat(reject.status).isEqualTo(NoteShareMailRecipientStatus.FAILED)
        assertThat(reject.reason).isEqualTo("Reject/Bad content")
    }

    @Test
    fun `SNS 봉투에 문자열로 든 이벤트도 읽는다`() {
        val inner = mapper.writeValueAsString(event("Delivery"))
        val envelope = """{"Type": "Notification", "MessageId": "sns-1", "Message": $inner}"""

        assertThat(parser.parse(envelope)!!.status).isEqualTo(NoteShareMailRecipientStatus.DELIVERED)
    }

    @Test
    fun `공유 메일 태그가 없거나 상태에 쓰지 않는 이벤트는 무시한다`() {
        assertThat(parser.parse(event("Delivery", kind = "INVITATION"))).isNull()
        assertThat(parser.parse(event("Open"))).isNull()
    }

    @Test
    fun `JSON 이 아니거나 접수 시각이 없으면 IllegalArgumentException 이다`() {
        assertThatThrownBy { parser.parse("not json") }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            parser.parse("""{"eventType": "Delivery", "mail": {"tags": {"heymoa_kind": ["NOTE_SHARE"]}}}""")
        }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun event(type: String, detail: String = "", kind: String = "NOTE_SHARE") = """
        {
          "eventType": "$type",
          "mail": {
            "timestamp": "2026-10-16T00:00:00.000Z",
            "messageId": "0102018f-ses-1",
            "destination": ["partner@example.com"],
            "tags": {
              "heymoa_kind": ["$kind"],
              "mail_id": ["0K9GVJT2C4Q22"],
              "recipient_id": ["0K9GVJT2C4Q23"]
            }
          }$detail
        }
    """.trimIndent()
}
