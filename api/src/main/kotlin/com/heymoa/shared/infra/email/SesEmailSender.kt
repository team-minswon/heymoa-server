package com.heymoa.shared.infra.email

import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import software.amazon.awssdk.awscore.exception.AwsServiceException
import software.amazon.awssdk.core.SdkBytes
import software.amazon.awssdk.core.exception.SdkException
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sesv2.SesV2Client
import software.amazon.awssdk.services.sesv2.model.Attachment
import software.amazon.awssdk.services.sesv2.model.AttachmentContentDisposition
import software.amazon.awssdk.services.sesv2.model.AttachmentContentTransferEncoding
import software.amazon.awssdk.services.sesv2.model.BadRequestException
import software.amazon.awssdk.services.sesv2.model.MessageHeader
import software.amazon.awssdk.services.sesv2.model.MessageRejectedException
import java.time.Duration
import java.util.Base64

/**
 * 첨부는 단순 형식(`Simple`)의 `attachments` 로 싣습니다. MIME 원문(`Raw`)으로 가면 multipart 경계·RFC 2047·2231 인코딩을 우리가 떠안습니다.
 * `MessageRejected`·`BadRequest` 만 [EmailRejectedException] 으로 바꿉니다(다시 보내도 같습니다). 그 밖은 SDK 예외 그대로 던져 큐가 다시 시도합니다.
 */
@Component
@ConditionalOnProperty("email.enabled", havingValue = "true")
class SesEmailSender(
    private val properties: EmailProperties,
    contents: List<EmailContent>,
    private val client: SesV2Client,
) : EmailSendPort {
    @Autowired
    constructor(properties: EmailProperties, contents: List<EmailContent>) : this(
        properties,
        contents,
        SesV2Client.builder()
            .region(Region.of(properties.region))
            // SDK 기본에는 API call timeout 이 없어 SES 가 응답을 안 주면 발송 워커가 무기한 붙잡힙니다
            .overrideConfiguration { config ->
                config.apiCallAttemptTimeout(Duration.ofSeconds(5))
                    .apiCallTimeout(Duration.ofSeconds(10))
            }
            .build(),
    )

    private val contentByKind = contents.associateBy { it.kind }

    private val log = LoggerFactory.getLogger(javaClass)

    @PreDestroy
    fun close() {
        client.close()
    }

    override fun send(email: EmailMessage) {
        val content = try {
            checkNotNull(contentByKind[email.kind]) { "본문을 그리는 곳이 없는 메일 종류입니다: ${email.kind}" }.render(email)
        } catch (e: Exception) {
            log.error(
                "이메일 본문 생성 실패: kind={}, referenceId={}, recipientId={}",
                email.kind,
                email.referenceId,
                email.recipientId,
                e,
            )
            throw e
        }
        log.info(
            "이메일 발송 시작: kind={}, referenceId={}, recipientId={}",
            email.kind,
            email.referenceId,
            email.recipientId,
        )
        val startedAt = System.currentTimeMillis()
        val response = try {
            client.sendEmail { request ->
                request.fromEmailAddress(fromAddress(email.fromName))
                    .destination { it.toAddresses(email.to) }
                email.replyTo?.let { request.replyToAddresses(it) }
                request.content { builder ->
                    builder.simple { simple ->
                        simple.subject {
                            it.data(content.subject).charset(Charsets.UTF_8.name())
                        }.body { body ->
                            // html 과 text 를 함께 싣습니다. HTML 을 안 그리는 클라이언트가 빈 메일을 받지 않고 스팸 점수도 낮습니다
                            content.html?.let { html -> body.html { it.data(html).charset(Charsets.UTF_8.name()) } }
                            body.text { it.data(content.text).charset(Charsets.UTF_8.name()) }
                        }
                        if (email.headers.isNotEmpty()) {
                            simple.headers(
                                email.headers.map { (name, value) ->
                                    MessageHeader.builder().name(name).value(value).build()
                                },
                            )
                        }
                        if (email.attachments.isNotEmpty()) {
                            simple.attachments(
                                email.attachments.map { attachment ->
                                    Attachment.builder()
                                        .fileName(attachment.fileName)
                                        .contentType(attachment.contentType)
                                        .contentDisposition(AttachmentContentDisposition.ATTACHMENT)
                                        .contentTransferEncoding(AttachmentContentTransferEncoding.BASE64)
                                        .rawContent(SdkBytes.fromByteArrayUnsafe(attachment.content))
                                        .build()
                                },
                            )
                        }
                    }
                }
            }
        } catch (e: AwsServiceException) {
            logFailure(email, e, startedAt)
            throw when (e) {
                is MessageRejectedException -> rejected(e, "MessageRejected", byRecipient = false)
                is BadRequestException -> rejected(e, "BadRequest", byRecipient = true)
                else -> e
            }
        } catch (e: SdkException) {
            logFailure(email, e, startedAt)
            throw e
        }
        log.info(
            "이메일 발송 완료: kind={}, referenceId={}, recipientId={}, statusCode={}, sesMessageId={}, attachmentCount={}, " +
                "elapsedMs={}",
            email.kind,
            email.referenceId,
            email.recipientId,
            response.sdkHttpResponse().statusCode(),
            response.messageId(),
            email.attachments.size,
            System.currentTimeMillis() - startedAt,
        )
    }

    /** 원본은 cause 로 넘기지 않습니다 — SES 원문 메시지에 수신 주소가 들어갈 수 있습니다. */
    private fun rejected(e: AwsServiceException, fallbackCode: String, byRecipient: Boolean) = EmailRejectedException(
        errorCode = e.awsErrorDetails()?.errorCode() ?: fallbackCode,
        byRecipient = byRecipient,
        statusCode = e.statusCode(),
        awsRequestId = e.requestId(),
    )

    private fun logFailure(email: EmailMessage, e: SdkException, startedAt: Long) {
        val elapsedMs = System.currentTimeMillis() - startedAt
        when (e) {
            is AwsServiceException -> log.warn(
                "이메일 발송 {}: kind={}, referenceId={}, recipientId={}, exception={}, statusCode={}, errorCode={}, " +
                    "awsRequestId={}, elapsedMs={}",
                if (e is MessageRejectedException || e is BadRequestException) "거절" else "실패",
                email.kind,
                email.referenceId,
                email.recipientId,
                e.javaClass.simpleName,
                e.statusCode(),
                e.awsErrorDetails()?.errorCode(),
                e.requestId(),
                elapsedMs,
            )

            else -> log.warn(
                "이메일 발송 실패: kind={}, referenceId={}, recipientId={}, exception={}, causeException={}, elapsedMs={}",
                email.kind,
                email.referenceId,
                email.recipientId,
                e.javaClass.simpleName,
                e.cause?.javaClass?.simpleName ?: "-",
                elapsedMs,
            )
        }
    }

    /**
     * SES 는 비 ASCII 표시 이름을 RFC 2047 encoded-word 로 받습니다. ASCII 이름도 늘 인코딩해 주소 구문을 깨지 못하게 합니다.
     * encoded-word 하나는 75자까지라 UTF-8 45바이트씩 끊되 글자 중간에서는 끊지 않습니다.
     */
    private fun fromAddress(name: String?): String {
        if (name.isNullOrBlank()) return properties.from
        return "${encodedWords(name)} <${properties.from}>"
    }

    private fun encodedWords(value: String): String {
        val words = mutableListOf<String>()
        val chunk = StringBuilder()
        var bytes = 0
        value.codePoints().forEach { codePoint ->
            val size = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
            if (bytes + size > ENCODED_WORD_BYTES) {
                words += encodedWord(chunk.toString())
                chunk.clear()
                bytes = 0
            }
            chunk.appendCodePoint(codePoint)
            bytes += size
        }
        if (chunk.isNotEmpty()) words += encodedWord(chunk.toString())
        return words.joinToString(" ")
    }

    private fun encodedWord(value: String) =
        "=?UTF-8?B?${Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8))}?="

    private companion object {
        const val ENCODED_WORD_BYTES = 45
    }
}
