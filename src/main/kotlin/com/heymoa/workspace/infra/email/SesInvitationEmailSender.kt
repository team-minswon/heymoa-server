package com.heymoa.workspace.infra.email

import com.heymoa.workspace.application.InvitationEmail
import com.heymoa.workspace.application.SendInvitationEmailHandler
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

    override fun send(email: InvitationEmail) {
        val startedAt = System.currentTimeMillis()
        client.sendEmail { request ->
            request.fromEmailAddress(properties.from)
                .destination { it.toAddresses(email.to) }
                .content { content ->
                    content.simple { simple ->
                        simple.subject { it.data(subjectOf(email)).charset(Charsets.UTF_8.name()) }
                            .body { body -> body.html { it.data(htmlOf(email)).charset(Charsets.UTF_8.name()) } }
                    }
                }
        }
        log.info(
            "초대 이메일 발송 완료: to={}, workspace={}, elapsedMs={}",
            email.to,
            email.workspaceName,
            System.currentTimeMillis() - startedAt,
        )
    }

    private fun subjectOf(email: InvitationEmail): String =
        "${email.inviterName}님이 ${email.workspaceName} 워크스페이스에 초대했습니다"

    private fun htmlOf(email: InvitationEmail): String = """
        <div style="font-family:sans-serif;max-width:480px;margin:0 auto;padding:32px 16px">
          <h2 style="font-weight:500">${email.workspaceName} 워크스페이스 초대</h2>
          <p>${email.inviterName}님이 회원님을 HeyMoa의 <b>${email.workspaceName}</b> 워크스페이스에 초대했습니다.</p>
          <p style="margin:28px 0">
            <a href="${email.acceptUrl}"
               style="background:#0c0a09;color:#ffffff;text-decoration:none;padding:12px 24px;border-radius:9999px">
              초대 수락하기</a>
          </p>
          <p style="color:#78716c;font-size:13px">이 링크는 1일 후 만료됩니다. 본인이 요청하지 않았다면 무시하세요.</p>
        </div>
    """.trimIndent()
}
