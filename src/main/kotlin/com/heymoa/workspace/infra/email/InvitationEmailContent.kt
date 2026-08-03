package com.heymoa.workspace.infra.email

import com.heymoa.workspace.application.InvitationEmail
import org.springframework.web.util.HtmlUtils

/**
 * 초대 메일 제목·본문을 만든다. 워크스페이스 이름과 초대자 이름은 사용자 입력이라
 * HTML 본문에서는 이스케이프한다 — 메일 안에 공격자 마크업이 실리면 안 된다.
 */
object InvitationEmailContent {
    fun subject(email: InvitationEmail): String = "${email.inviterName}님이 ${email.workspaceName} 워크스페이스에 초대했습니다"

    fun html(email: InvitationEmail): String {
        val workspaceName = HtmlUtils.htmlEscape(email.workspaceName)
        val inviterName = HtmlUtils.htmlEscape(email.inviterName)
        return """
            <div style="font-family:sans-serif;max-width:480px;margin:0 auto;padding:32px 16px">
              <h2 style="font-weight:500">$workspaceName 워크스페이스 초대</h2>
              <p>${inviterName}님이 회원님을 HeyMoa의 <b>$workspaceName</b> 워크스페이스에 초대했습니다.</p>
              <p style="margin:28px 0">
                <a href="${email.acceptUrl}"
                   style="background:#0c0a09;color:#ffffff;text-decoration:none;padding:12px 24px;border-radius:9999px">
                  초대 수락하기</a>
              </p>
              <p style="color:#78716c;font-size:13px">이 링크는 1일 후 만료됩니다. 본인이 요청하지 않았다면 무시하세요.</p>
            </div>
        """.trimIndent()
    }
}
