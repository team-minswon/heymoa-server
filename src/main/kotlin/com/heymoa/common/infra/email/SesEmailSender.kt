package com.heymoa.common.infra.email

import com.heymoa.common.application.email.EmailContent
import com.heymoa.common.application.email.EmailMessage
import com.heymoa.common.application.email.SendEmailHandler
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sesv2.SesV2Client
import java.time.Duration

/**
 * 자격 증명을 명시하지 않고 SDK 기본 체인에 맡긴다. 프로덕션에서는 그 체인의 마지막 단계인
 * EC2 인스턴스 메타데이터(IMDS)가 `heymoa-ec2-role`의 임시 자격증명을 준다 — 액세스 키를
 * 만들지도, 배포 환경변수로 넣지도 않는다(`deploy/app/README.md`).
 *
 * 샌드박스 모드에서는 SES에 인증된 수신자에게만 발송된다 — 실사용 전 프로덕션 액세스 신청 필요.
 */
@Component
@ConditionalOnProperty("invitation.email.enabled", havingValue = "true")
class SesEmailSender(private val properties: EmailProperties, contents: List<EmailContent>) : SendEmailHandler {
    private val contentByKind = contents.associateBy { it.kind }

    private val log = LoggerFactory.getLogger(javaClass)

    private val client: SesV2Client = SesV2Client.builder()
        .region(Region.of(properties.region))
        // SDK 기본에는 API call timeout이 없다 — SES가 응답을 안 주면 발송 워커가 무기한
        // 붙잡히고 큐가 차면 이후 초대가 전부 접수 실패로 빠진다. 상한을 박는다
        .overrideConfiguration { config ->
            config.apiCallAttemptTimeout(Duration.ofSeconds(5))
                .apiCallTimeout(Duration.ofSeconds(10))
        }
        .build()

    @PreDestroy
    fun close() {
        client.close()
    }

    override fun send(email: EmailMessage) {
        val content = checkNotNull(contentByKind[email.kind]) { "본문을 그리는 곳이 없는 메일 종류입니다: ${email.kind}" }
            .render(email)
        // 외부 호출 경계 — 나갈 때·돌아올 때를 식별자로 남긴다. 수신자·이름·본문 원문은 로그에 넣지 않는다
        log.info("이메일 발송 시작: kind={}, referenceId={}", email.kind, email.referenceId)
        val startedAt = System.currentTimeMillis()
        val response = client.sendEmail { request ->
            request.fromEmailAddress(properties.from)
                .destination { it.toAddresses(email.to) }
            // 답장 주소가 있는 메일에만 싣는다 — 빈 목록을 명시해 보내지 않는다
            email.replyTo?.let { request.replyToAddresses(it) }
            request.content { c ->
                c.simple { simple ->
                    simple.subject {
                        it.data(content.subject).charset(Charsets.UTF_8.name())
                    }.body { body ->
                        // html과 text를 함께 싣는다 — HTML을 안 그리는 클라이언트가 빈 메일을
                        // 받지 않고, 대체본이 있는 메일에 스팸 필터가 더 낮은 점수를 준다
                        content.html?.let { html -> body.html { it.data(html).charset(Charsets.UTF_8.name()) } }
                        body.text { it.data(content.text).charset(Charsets.UTF_8.name()) }
                    }
                }
            }
        }
        log.info(
            "이메일 발송 완료: kind={}, referenceId={}, statusCode={}, messageId={}, elapsedMs={}",
            email.kind,
            email.referenceId,
            response.sdkHttpResponse().statusCode(),
            response.messageId(),
            System.currentTimeMillis() - startedAt,
        )
    }
}
