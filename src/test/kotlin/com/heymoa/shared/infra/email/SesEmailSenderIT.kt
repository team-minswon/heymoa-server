package com.heymoa.shared.infra.email

import com.heymoa.shared.application.email.EmailAttachment
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.MailKind
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sesv2.SesV2Client
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.Base64

/**
 * SES 로 실제 나가는 요청 본문을 본다. 첨부가 있는 메일은 단순 형식에 첨부를 싣고, 첨부가 없는 메일(초대·회의 결과)은
 * 첨부 키도 표시 이름도 없이 지금까지와 같은 요청이 나가는가.
 */
class SesEmailSenderIT {
    private val server = MockWebServer().apply { start() }

    private val sender = SesEmailSender(
        EmailProperties(enabled = true, from = FROM, configurationSet = CONFIGURATION_SET),
        MailKind.entries.map(::StubContent),
        SesV2Client.builder()
            .region(Region.AP_NORTHEAST_2)
            .endpointOverride(server.url("/").toUri())
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
            .build(),
    )

    @AfterEach
    fun tearDown() {
        sender.close()
        server.shutdown()
    }

    @Test
    fun `첨부가 없는 메일은 첨부와 표시 이름 없이 나간다`() {
        val request = send(Message(MailKind.INVITATION))

        assertThat(request.path("FromEmailAddress").asString()).isEqualTo(FROM)
        assertThat(request.path("Destination").path("ToAddresses")[0].asString()).isEqualTo(TO)
        assertThat(request.path("ReplyToAddresses").isMissingNode).isTrue()
        // 태그가 없는 메일은 구성 세트도 태그도 싣지 않습니다 — 이벤트를 받지 않습니다
        assertThat(request.path("ConfigurationSetName").isMissingNode).isTrue()
        assertThat(request.path("EmailTags").isMissingNode).isTrue()
        val simple = request.path("Content").path("Simple")
        assertThat(simple.path("Attachments").isMissingNode).isTrue()
        assertThat(simple.path("Subject").path("Data").asString()).isEqualTo("제목 INVITATION")
        assertThat(simple.path("Body").path("Text").path("Data").asString()).isEqualTo("본문")
        assertThat(simple.path("Body").path("Html").path("Data").asString()).isEqualTo("<p>본문</p>")
    }

    @Test
    fun `첨부가 있는 메일은 단순 형식에 PDF 를 싣고 표시 이름을 인코딩해 발신 주소 앞에 둔다`() {
        val pdf = "%PDF-1.7\n".toByteArray()
        val request = send(
            Message(
                kind = MailKind.NOTE_SHARE,
                replyTo = "requester@example.com",
                fromName = "홍길동 \"<evil@x.test>\" (HeyMoa)",
                attachments = listOf(EmailAttachment("회의록_주간 회의_20261015.pdf", "application/pdf", pdf)),
            ),
        )

        val from = request.path("FromEmailAddress").asString()
        assertThat(from).endsWith(" <$FROM>").doesNotContain("evil@x.test")
        assertThat(decodeWords(from.removeSuffix(" <$FROM>"))).isEqualTo("홍길동 \"<evil@x.test>\" (HeyMoa)")
        assertThat(from.removeSuffix(" <$FROM>").split(" ")).allSatisfy {
            assertThat(it.length).isLessThanOrEqualTo(75)
        }
        assertThat(request.path("ReplyToAddresses")[0].asString()).isEqualTo("requester@example.com")
        val attachment = request.path("Content").path("Simple").path("Attachments")[0]
        assertThat(attachment.path("FileName").asString()).isEqualTo("회의록_주간 회의_20261015.pdf")
        assertThat(attachment.path("ContentType").asString()).isEqualTo("application/pdf")
        assertThat(attachment.path("ContentDisposition").asString()).isEqualTo("ATTACHMENT")
        assertThat(attachment.path("ContentTransferEncoding").asString()).isEqualTo("BASE64")
        assertThat(Base64.getDecoder().decode(attachment.path("RawContent").asString())).isEqualTo(pdf)
    }

    @Test
    fun `태그가 있는 메일은 구성 세트와 태그를 싣고 SES 메시지 id 를 돌려준다`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"MessageId":"m-tagged"}"""))

        val messageId = sender.send(
            Message(
                MailKind.NOTE_SHARE,
                tags = mapOf(
                    "heymoa_kind" to "NOTE_SHARE",
                    "recipient_id" to "R1",
                ),
            ),
        )

        assertThat(messageId).isEqualTo("m-tagged")
        val request = ObjectMapper().readTree(server.takeRequest().body.readUtf8())
        assertThat(request.path("ConfigurationSetName").asString()).isEqualTo(CONFIGURATION_SET)
        val tags = request.path("EmailTags")
        assertThat((0 until tags.size()).map { tags[it].path("Name").asString() to tags[it].path("Value").asString() })
            .containsExactly("heymoa_kind" to "NOTE_SHARE", "recipient_id" to "R1")
    }

    @Test
    fun `SES 가 받는 사람 탓으로 거절하면 오류 코드만 실은 EmailRejectedException 이다`() {
        server.enqueue(
            MockResponse().setResponseCode(400)
                .setHeader("x-amzn-ErrorType", "MessageRejected")
                .setBody("""{"message":"Email address is not verified: to@example.com"}"""),
        )

        assertThatThrownBy { sender.send(Message(MailKind.NOTE_SHARE)) }
            .isInstanceOfSatisfying(EmailRejectedException::class.java) {
                assertThat(it.reason).isEqualTo("MessageRejected")
                assertThat(it.message).doesNotContain(TO)
            }
    }

    @Test
    fun `스로틀링은 거절이 아니라 SDK 예외 그대로라 큐가 다시 보낸다`() {
        repeat(4) {
            server.enqueue(
                MockResponse().setResponseCode(429)
                    .setHeader("x-amzn-ErrorType", "TooManyRequestsException")
                    .setBody("""{"message":"Maximum sending rate exceeded."}"""),
            )
        }

        assertThatThrownBy { sender.send(Message(MailKind.NOTE_SHARE)) }
            .isNotInstanceOf(EmailRejectedException::class.java)
    }

    private fun send(message: EmailMessage): JsonNode {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"MessageId":"m-1"}"""))
        sender.send(message)
        val recorded = server.takeRequest()
        assertThat(recorded.path).isEqualTo("/v2/email/outbound-emails")
        return ObjectMapper().readTree(recorded.body.readUtf8())
    }

    private fun decodeWords(value: String): String = value.split(" ").joinToString("") {
        String(Base64.getDecoder().decode(it.removePrefix("=?UTF-8?B?").removeSuffix("?=")), Charsets.UTF_8)
    }

    private class StubContent(override val kind: MailKind) : EmailContent {
        override fun render(email: EmailMessage) = RenderedEmail("제목 ${email.kind}", "<p>본문</p>", "본문")
    }

    private data class Message(
        override val kind: MailKind,
        override val replyTo: String? = null,
        override val fromName: String? = null,
        override val attachments: List<EmailAttachment> = emptyList(),
        override val tags: Map<String, String> = emptyMap(),
    ) : EmailMessage {
        override val referenceId = "0HZXEC1MK6P2Z"
        override val to = TO
    }

    private companion object {
        const val FROM = "no-reply@heymoa.app"
        const val TO = "to@example.com"
        const val CONFIGURATION_SET = "heymoa-mail-events"
    }
}
