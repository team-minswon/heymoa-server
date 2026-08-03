package com.heymoa.workspace.infra.email

import com.heymoa.workspace.application.InvitationEmail
import com.heymoa.workspace.application.SendInvitationEmailHandler
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sesv2.SesV2Client

/**
 * 자격 증명은 SDK 기본 체인(배포 환경변수 AWS_ACCESS_KEY_ID/SECRET)을 쓴다.
 * 샌드박스 모드에서는 SES에 인증된 수신자에게만 발송된다 — 실사용 전 프로덕션 액세스 신청 필요.
 */
@Component
@ConditionalOnProperty("invitation.email.enabled", havingValue = "true")
class SesInvitationEmailSender(private val properties: InvitationEmailProperties) : SendInvitationEmailHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    private val client: SesV2Client = SesV2Client.builder()
        .region(Region.of(properties.region))
        .build()

    @PreDestroy
    fun close() {
        client.close()
    }

    override fun send(email: InvitationEmail) {
        // 외부 호출 경계 — 나갈 때·돌아올 때를 식별자로 남긴다. 수신자·이름 원문은 로그에 넣지 않는다
        log.info("초대 이메일 발송 시작: invitationId={}", email.invitationId)
        val startedAt = System.currentTimeMillis()
        val response = client.sendEmail { request ->
            request.fromEmailAddress(properties.from)
                .destination { it.toAddresses(email.to) }
                .content { content ->
                    content.simple { simple ->
                        simple.subject {
                            it.data(InvitationEmailContent.subject(email)).charset(Charsets.UTF_8.name())
                        }.body { body ->
                            body.html { it.data(InvitationEmailContent.html(email)).charset(Charsets.UTF_8.name()) }
                        }
                    }
                }
        }
        log.info(
            "초대 이메일 발송 완료: invitationId={}, statusCode={}, messageId={}, elapsedMs={}",
            email.invitationId,
            response.sdkHttpResponse().statusCode(),
            response.messageId(),
            System.currentTimeMillis() - startedAt,
        )
    }
}
