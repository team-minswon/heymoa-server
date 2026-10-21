package com.heymoa.workspace.infra.email

import com.heymoa.shared.application.WebLinks
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.singleLine
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import com.heymoa.workspace.application.InvitationEmail
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine
import java.time.ZoneId

/**
 * 초대 메일 제목·본문을 만든다. HTML 본문은 공통 틀(`templates/email/layout.html`, [MailLayout]) 위에서
 * `templates/email/invitation.html` 이 본문 자리만 그린다. 초대는 필수 메일이라 푸터에 설정·수신거부 링크가 없다.
 * 수락 링크에는 고정 UTM 을 붙인다([WebLinks.fromMail]).
 *
 * 워크스페이스 이름과 초대자 이름은 사용자 입력이라 `th:text`·`th:href` 가 이스케이프한다 —
 * 메일 안에 공격자 마크업이 실리면 안 된다.
 *
 * 평문 본문에서는 [singleLine]으로 이름을 한 줄로 접는다. APP-376부터 도메인이 저장 시점에 이미
 * 접지만 여기서도 접는 것은 **의도한 중복**이다 — 렌더러가 입력을 신뢰하지 않아야 나중에 다른
 * 경로(백필, 외부 동기화)로 들어온 값에도 안전하다. HTML 본문에는 안 쓴다. 거기서는 줄바꿈이
 * 그냥 공백이고 마크업은 템플릿이 막는다.
 */
@Component
class InvitationEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.INVITATION

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is InvitationEmail) { "초대 메일이 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email), html(email), text(email))
    }

    /** 워크스페이스 이름 뒤에 "워크스페이스"를 붙이지 않는다 — 이름이 그 말로 끝나면 두 번 반복된다. */
    fun subject(email: InvitationEmail): String =
        "${MailLayout.SUBJECT_PREFIX}${singleLine(email.inviterName)}님이 ${singleLine(email.workspaceName)}에 초대했습니다"

    fun html(email: InvitationEmail): String {
        val preheader = "${singleLine(email.inviterName)}님이 ${singleLine(email.workspaceName)}에 초대했습니다."
        val context = MailLayout.context(preheader, ACTION_LABEL, acceptUrl(email), MailFooter.Required).apply {
            setVariable("workspaceName", email.workspaceName)
            setVariable("inviterName", email.inviterName)
            setVariable("workspaceSuffix", needsWorkspaceSuffix(email.workspaceName))
            setVariable("expiresAt", expiresAtText(email))
        }
        // 앞머리의 파서 주석이 남기고 간 빈 줄을 턴다
        return templateEngine.process(TEMPLATE, context).trim()
    }

    /**
     * HTML을 안 그리는 클라이언트를 위한 대체본. 스팸 필터도 두 벌이 다 있는 메일에 더 낮은
     * 점수를 준다. 마크업 이스케이프는 필요 없지만 — 태그로 해석될 자리가 없다 — **줄바꿈은
     * 접어야 한다.** 평문에서는 줄바꿈이 구조라, 워크스페이스 이름에 개행을 넣으면 가짜 수락
     * 안내와 남의 URL을 별도 줄로 실을 수 있다. 우리 도메인은 DKIM 인증돼 있어서 그 피싱이
     * 신뢰받는 발신자로 나간다.
     */
    fun text(email: InvitationEmail): String =
        """
        ${singleLine(email.inviterName)}님이 회원님을 ${workspaceLabel(email.workspaceName)}에 초대했습니다.
        초대를 수락하면 바로 참여할 수 있습니다.

        아래 주소를 열어 초대를 수락하세요.
        ${acceptUrl(email)}

        이 링크는 ${expiresAtText(email)}에 만료됩니다.
        본인이 요청하지 않았다면 무시하세요.
        """.trimIndent() + "\n\n" + MailLayout.textFooter(MailFooter.Required)

    /** 본문은 「{이름} 워크스페이스에」로 쓰되, 이름이 이미 그 말로 끝나면 덧붙이지 않는다(두 번 반복되지 않게). */
    private fun needsWorkspaceSuffix(name: String) = !singleLine(name).trimEnd().endsWith(WORKSPACE)

    private fun workspaceLabel(name: String) =
        if (needsWorkspaceSuffix(name)) "${singleLine(name)} $WORKSPACE" else singleLine(name)

    private fun acceptUrl(email: InvitationEmail) = WebLinks.fromMail(email.acceptUrl, kind)

    /**
     * `8월 5일 오전 10시 45분`. 날짜만 주면 오늘인지 내일인지를 받는 사람이 세어야 하므로 시각까지 적는다.
     *
     * **분을 버리지 않는다.** 만료는 생성 + 1일이라 정시에 걸리는 일이 거의 없는데, 버리면 표시가
     * 실제보다 최대 59분 이르다 — 10시 30분에 열어본 사람이 "10시 만료"를 보고 이미 끝났다고
     * 포기한다. 아직 15분 남았는데도. 정각일 때만 분을 생략한다(`9시 0분`은 사람이 안 쓰는 말이다).
     */
    private fun expiresAtText(email: InvitationEmail): String {
        val at = email.expiresAt.atZone(DISPLAY_ZONE)
        val meridiem = if (at.hour < 12) "오전" else "오후"
        // 12시간제에서 자정과 정오는 둘 다 12다. `% 12`만 하면 자정이 "오전 0시"가 된다.
        val hour = if (at.hour % 12 == 0) 12 else at.hour % 12
        val minute = if (at.minute == 0) "" else " ${at.minute}분"
        return "${at.monthValue}월 ${at.dayOfMonth}일 $meridiem ${hour}시$minute"
    }

    companion object {
        const val TEMPLATE = "email/invitation"
        private const val ACTION_LABEL = "초대 수락하기"
        private const val WORKSPACE = "워크스페이스"

        /** 지금 제품이 한국어 사용자만 상대하므로 만료 시각도 KST로 읽는다. */
        private val DISPLAY_ZONE = ZoneId.of("Asia/Seoul")
    }
}
