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
 * 자격 증명을 명시하지 않고 SDK 기본 체인에 맡긴다. 프로덕션에서는 그 체인의 마지막 단계인
 * EC2 인스턴스 메타데이터(IMDS)가 `heymoa-ec2-role`의 임시 자격증명을 준다 — 액세스 키를
 * 만들지도, 배포 환경변수로 넣지도 않는다(`deploy/app/README.md`).
 *
 * 샌드박스 모드에서는 SES에 인증된 수신자에게만 발송된다 — 실사용 전 프로덕션 액세스 신청 필요.
 *
 * **첨부는 단순 형식(`Simple`)의 `attachments` 로 싣는다.** 쓰는 SDK(2.54.3)의 SESv2 `Message` 가 첨부를 받으므로 MIME 원문
 * (`Raw`)을 직접 짜지 않는다 — 원문으로 가면 multipart 경계, base64 줄바꿈, 비 ASCII 제목·파일 이름의 RFC 2047·2231 인코딩을
 * 우리가 떠안는다. 단순 형식이면 SES 가 MIME 을 짓는다. 첨부가 없는 메일(초대·회의 결과)은 `attachments` 를 아예 싣지 않아
 * 지금까지와 같은 요청이 나간다.
 *
 * **받는 사람 탓의 거절만 [EmailRejectedException] 으로 바꾼다** — `MessageRejected`(SES 가 내용을 거부)와 `BadRequest`(형식이
 * 틀린 주소 등)는 다시 보내도 같다. 계정 정지·발신 도메인 미인증·스로틀링·5xx 는 SDK 예외 그대로 던져 큐가 다시 시도한다.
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
            // SDK 기본에는 API call timeout이 없다 — SES가 응답을 안 주면 발송 워커가 무기한
            // 붙잡히고 큐가 차면 이후 초대가 전부 접수 실패로 빠진다. 상한을 박는다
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

    /**
     * 발송 실패를 남기는 곳은 여기 한 곳입니다. 부르는 쪽(소비자)은 지표만 세고 다시 던집니다 — 같은 실패가 여러 줄로 남지 않게
     * 합니다. 줄은 `referenceId`(도메인 id)와 `recipientId` 로 찾습니다.
     */
    override fun send(email: EmailMessage) {
        val content = try {
            checkNotNull(contentByKind[email.kind]) { "본문을 그리는 곳이 없는 메일 종류입니다: ${email.kind}" }.render(email)
        } catch (e: Exception) {
            // 우리 쪽 결함이다. SES 를 부르기 전이라 외부 응답을 안고 있지 않다
            log.error(
                "이메일 본문 생성 실패: kind={}, referenceId={}, recipientId={}",
                email.kind,
                email.referenceId,
                email.recipientId,
                e,
            )
            throw e
        }
        // 외부 호출 경계 — 나갈 때·돌아올 때를 식별자로 남깁니다. 수신자·이름·본문 원문은 로그에 넣지 않습니다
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
                // 답장 주소가 있는 메일에만 싣습니다 — 빈 목록을 명시해 보내지 않습니다
                email.replyTo?.let { request.replyToAddresses(it) }
                request.content { builder ->
                    builder.simple { simple ->
                        simple.subject {
                            it.data(content.subject).charset(Charsets.UTF_8.name())
                        }.body { body ->
                            // html과 text를 함께 싣는다 — HTML을 안 그리는 클라이언트가 빈 메일을
                            // 받지 않고, 대체본이 있는 메일에 스팸 필터가 더 낮은 점수를 준다
                            content.html?.let { html -> body.html { it.data(html).charset(Charsets.UTF_8.name()) } }
                            body.text { it.data(content.text).charset(Charsets.UTF_8.name()) }
                        }
                        // 헤더가 있는 메일(선택 메일의 수신거부 원클릭)에만 싣습니다. 순서를 지킵니다 — List-Unsubscribe 가 먼저입니다
                        if (email.headers.isNotEmpty()) {
                            simple.headers(
                                email.headers.map { (name, value) ->
                                    MessageHeader.builder().name(name).value(value).build()
                                },
                            )
                        }
                        // 첨부가 있는 메일에만 싣습니다 — 빈 목록을 명시해 보내지 않습니다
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

    /** 원본은 cause 로 넘기지 않습니다 — SES 원문 메시지에 수신 주소가 들어갈 수 있습니다([EmailRejectedException]). */
    private fun rejected(e: AwsServiceException, fallbackCode: String, byRecipient: Boolean) = EmailRejectedException(
        errorCode = e.awsErrorDetails()?.errorCode() ?: fallbackCode,
        byRecipient = byRecipient,
        statusCode = e.statusCode(),
        awsRequestId = e.requestId(),
    )

    /**
     * SES 거부 메시지에는 수신자 이메일이 들어갈 수 있어 예외를 통째로 넘기지 않고 구조 필드만 남깁니다. 받는 사람·내용 탓의
     * 거절은 다시 보내도 같아 `거절`, 그 밖(스로틀링·5xx·네트워크)은 큐가 다시 보내는 `실패`입니다.
     */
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
     * 표시 이름이 있으면 `이름 <발신 주소>` 로 보냅니다. 주소는 늘 설정의 발신 주소라 SPF·DKIM 은 그대로입니다.
     *
     * SES 는 비 ASCII 표시 이름을 RFC 2047 encoded-word 로 받습니다. ASCII 이름도 늘 인코딩합니다 — 따옴표·쉼표·꺾쇠를
     * 따로 이스케이프하지 않아도 이름이 주소 구문을 깨지 못합니다. encoded-word 하나는 75자까지라 UTF-8 45바이트(base64 60자)씩
     * 끊되 글자 중간에서는 끊지 않습니다. 사이의 공백은 받는 쪽이 디코드하며 지웁니다.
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
