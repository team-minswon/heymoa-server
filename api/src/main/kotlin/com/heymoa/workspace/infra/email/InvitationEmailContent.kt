package com.heymoa.workspace.infra.email

import com.heymoa.shared.application.WebLinks
import com.heymoa.shared.application.email.EmailContent
import com.heymoa.shared.application.email.EmailMessage
import com.heymoa.shared.application.email.RenderedEmail
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.domain.singleLine
import com.heymoa.shared.infra.email.MailFooter
import com.heymoa.shared.infra.email.MailLayout
import com.heymoa.workspace.application.InvitationEmail
import org.springframework.stereotype.Component
import org.thymeleaf.spring6.SpringTemplateEngine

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
 *
 * 문구는 메일 언어마다 한 벌이다([Text], APP-1509). 받는 사람이 가입자면 그 사람의 언어, 아니면 초대한 사람의 언어다.
 */
@Component
class InvitationEmailContent(private val templateEngine: SpringTemplateEngine) : EmailContent {
    override val kind = MailKind.INVITATION

    override fun render(email: EmailMessage): RenderedEmail {
        check(email is InvitationEmail) { "초대 메일이 아닙니다: ${email.kind}" }
        return RenderedEmail(subject(email), html(email), text(email))
    }

    fun subject(email: InvitationEmail): String = MailLayout.SUBJECT_PREFIX +
        text(email.language).subject(singleLine(email.inviterName), singleLine(email.workspaceName))

    fun html(email: InvitationEmail): String {
        val t = text(email.language)
        val inviter = singleLine(email.inviterName)
        val preheader = t.preheader(inviter, singleLine(email.workspaceName))
        val context = MailLayout.context(
            preheader,
            t.actionLabel,
            acceptUrl(email),
            MailFooter.Required,
            language = email.language,
        ).apply {
            setVariable("t", t)
            setVariable("heading", t.heading(email.workspaceName))
            setVariable("intro", listOf(t.invited(inviter, workspaceLabel(email)), t.join))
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
    fun text(email: InvitationEmail): String {
        val t = text(email.language)
        return listOf(
            t.invited(singleLine(email.inviterName), workspaceLabel(email)),
            t.join,
            "",
            t.openBelow,
            acceptUrl(email),
            "",
            t.linkExpires(expiresAtText(email)),
            t.ignore,
        ).joinToString("\n") + "\n\n" + MailLayout.textFooter(MailFooter.Required, email.language)
    }

    /**
     * 본문은 「{이름} 워크스페이스에」로 쓰되, 이름이 이미 그 말로 끝나면 덧붙이지 않는다(두 번 반복되지 않게). 제목에는 붙이지 않는다.
     * 영어판은 「the {이름} workspace」다.
     */
    private fun workspaceLabel(email: InvitationEmail): String {
        val name = singleLine(email.workspaceName)
        val word = text(email.language).workspaceWord
        return if (name.trimEnd().endsWith(word, ignoreCase = true)) name else text(email.language).withWord(name)
    }

    private fun acceptUrl(email: InvitationEmail) = WebLinks.fromMail(email.acceptUrl, kind)

    /**
     * `8월 5일 오전 10시 45분`. 날짜만 주면 오늘인지 내일인지를 받는 사람이 세어야 하므로 시각까지 적는다.
     *
     * **분을 버리지 않는다.** 만료는 생성 + 1일이라 정시에 걸리는 일이 거의 없는데, 버리면 표시가
     * 실제보다 최대 59분 이르다 — 10시 30분에 열어본 사람이 "10시 만료"를 보고 이미 끝났다고
     * 포기한다. 아직 15분 남았는데도. 정각일 때만 분을 생략한다(`9시 0분`은 사람이 안 쓰는 말이다).
     * 영어판은 [MailLayout.at] 의 형식(요일·시간대 포함)이다.
     */
    private fun expiresAtText(email: InvitationEmail): String {
        if (email.language == Language.EN) return MailLayout.at(email.expiresAt, Language.EN)
        val at = email.expiresAt.atZone(SERVICE_ZONE)
        val meridiem = if (at.hour < 12) "오전" else "오후"
        // 12시간제에서 자정과 정오는 둘 다 12다. `% 12`만 하면 자정이 "오전 0시"가 된다.
        val hour = if (at.hour % 12 == 0) 12 else at.hour % 12
        val minute = if (at.minute == 0) "" else " ${at.minute}분"
        return "${at.monthValue}월 ${at.dayOfMonth}일 $meridiem ${hour}시$minute"
    }

    /** 초대 메일 문구 한 벌. 이름·시각이 들어가는 문장은 함수다. */
    class Text(
        val title: String,
        val actionLabel: String,
        val workspaceWord: String,
        val join: String,
        val openBelow: String,
        val ignore: String,
        val subject: (inviter: String, workspace: String) -> String,
        val preheader: (inviter: String, workspace: String) -> String,
        val heading: (workspace: String) -> String,
        val invited: (inviter: String, workspaceLabel: String) -> String,
        val withWord: (workspace: String) -> String,
        /** 만료 시각 앞뒤 글. 시각은 템플릿이 줄바꿈 없이 묶는다 */
        val expiresBefore: String,
        val expiresAfter: String,
        val linkExpires: (at: String) -> String,
    )

    companion object {
        const val TEMPLATE = "email/invitation"

        private val KO = Text(
            title = "HeyMoa 워크스페이스 초대",
            actionLabel = "초대 수락하기",
            workspaceWord = "워크스페이스",
            join = "초대를 수락하면 바로 참여할 수 있습니다.",
            openBelow = "아래 주소를 열어 초대를 수락하세요.",
            ignore = "본인이 요청하지 않았다면 무시하세요.",
            // 워크스페이스 이름 뒤에 "워크스페이스"를 붙이지 않는다 — 이름이 그 말로 끝나면 두 번 반복된다
            subject = { inviter, workspace -> "${inviter}님이 ${workspace}에 초대했습니다" },
            preheader = { inviter, workspace -> "${inviter}님이 ${workspace}에 초대했습니다." },
            heading = { workspace -> "${workspace}에 초대합니다" },
            invited = { inviter, workspace -> "${inviter}님이 회원님을 ${workspace}에 초대했습니다." },
            withWord = { workspace -> "$workspace 워크스페이스" },
            expiresBefore = "",
            expiresAfter = "에 만료됩니다.",
            linkExpires = { at -> "이 링크는 ${at}에 만료됩니다." },
        )

        private val EN = Text(
            title = "HeyMoa workspace invitation",
            actionLabel = "Accept invitation",
            workspaceWord = "workspace",
            join = "Accept the invitation to join right away.",
            openBelow = "Open the link below to accept the invitation.",
            ignore = "If you weren't expecting this, you can ignore it.",
            subject = { inviter, workspace -> "$inviter invited you to $workspace" },
            preheader = { inviter, workspace -> "$inviter invited you to $workspace." },
            heading = { workspace -> "You're invited to $workspace" },
            invited = { inviter, workspace -> "$inviter invited you to $workspace." },
            withWord = { workspace -> "the $workspace workspace" },
            expiresBefore = "Expires ",
            expiresAfter = ".",
            linkExpires = { at -> "This link expires $at." },
        )

        fun text(language: Language): Text = when (language) {
            Language.KO -> KO
            Language.EN -> EN
        }
    }
}
