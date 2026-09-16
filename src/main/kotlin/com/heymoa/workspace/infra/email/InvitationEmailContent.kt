package com.heymoa.workspace.infra.email

import com.heymoa.common.domain.singleLine
import com.heymoa.workspace.application.InvitationEmail
import org.springframework.web.util.HtmlUtils
import java.time.ZoneId

/**
 * 초대 메일 제목·본문을 만든다. 워크스페이스 이름과 초대자 이름은 사용자 입력이라
 * HTML 본문에서는 이스케이프한다 — 메일 안에 공격자 마크업이 실리면 안 된다.
 *
 * **table 레이아웃과 인라인 스타일만 쓴다.** flex·grid·외부 스타일시트를 해석하지 않는
 * 클라이언트가 아직 많고(Outlook 계열), 거기서 레이아웃이 통째로 무너진다.
 *
 * 디스플레이 서체로 제품과 같은 EB Garamond를 지정하지만 메일은 웹폰트를 못 받으므로 실제로는
 * Georgia로 떨어진다 — 그 폴백까지가 의도한 모습이다. 로고 이미지를 쓰지 않는 것도 같은 계열의
 * 판단이다. 많은 클라이언트가 이미지를 기본 차단해서, 차단되면 머리가 빈칸이 된다.
 *
 * 평문 본문에서는 [singleLine]으로 이름을 한 줄로 접는다. APP-376부터 도메인이 저장 시점에 이미
 * 접지만 여기서도 접는 것은 **의도한 중복**이다 — 렌더러가 입력을 신뢰하지 않아야 나중에 다른
 * 경로(백필, 외부 동기화)로 들어온 값에도 안전하다. HTML 본문에는 안 쓴다. 거기서는 줄바꿈이
 * 그냥 공백이고 마크업은 `htmlEscape`가 막는다.
 */
object InvitationEmailContent {
    /** 지금 제품이 한국어 사용자만 상대하므로 만료 시각도 KST로 읽는다. */
    private val DISPLAY_ZONE = ZoneId.of("Asia/Seoul")

    /** 워크스페이스 이름 뒤에 "워크스페이스"를 붙이지 않는다 — 이름이 그 말로 끝나면 두 번 반복된다. */
    fun subject(email: InvitationEmail): String =
        "${singleLine(email.inviterName)}님이 ${singleLine(email.workspaceName)}에 초대했습니다"

    fun html(email: InvitationEmail): String {
        val workspaceName = HtmlUtils.htmlEscape(email.workspaceName)
        val inviterName = HtmlUtils.htmlEscape(email.inviterName)
        val acceptUrl = HtmlUtils.htmlEscape(email.acceptUrl)
        val serif = "'EB Garamond',Georgia,serif"
        val sans = "Inter,-apple-system,'Apple SD Gothic Neo',sans-serif"
        val button = "display:inline-block;background:#0c0a09;color:#ffffff;font-family:$sans;" +
            "font-size:14px;font-weight:500;text-decoration:none;padding:13px 30px;border-radius:9999px"
        return """
            <table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="background:#f5f5f5">
              <tr><td align="center" style="padding:44px 28px 40px">
                <table role="presentation" width="100%" cellpadding="0" cellspacing="0" style="max-width:420px">
                  <tr><td align="center">
                    <div style="font-family:$serif;font-size:16px;color:#a8a29e;letter-spacing:.02em">HeyMoa</div>
                  </td></tr>
                  <tr><td align="center" style="padding-top:30px">
                    <div style="font-family:$serif;font-size:30px;line-height:1.35;color:#0c0a09">
                      ${workspaceName}에<br>초대합니다
                    </div>
                  </td></tr>
                  <tr><td align="center" style="padding-top:18px">
                    <p style="margin:0;font-family:$sans;font-size:14px;line-height:1.8;color:#4e4e4e">
                      ${inviterName}님이 회원님을 이 워크스페이스로 부릅니다.<br>수락하면 바로 합류합니다.
                    </p>
                  </td></tr>
                  <tr><td align="center" style="padding-top:30px">
                    <a href="$acceptUrl"
                       style="$button">
                      초대 수락하기</a>
                  </td></tr>
                  <tr><td align="center" style="padding-top:34px">
                    <div style="width:34px;height:1px;background:#d6d3d1;margin:0 auto;line-height:1px">&nbsp;</div>
                  </td></tr>
                  <tr><td align="center" style="padding-top:16px">
                    <p style="margin:0;font-family:$sans;font-size:12px;line-height:1.75;color:#777169">
                      ${expiresAtText(email)}에 만료됩니다.<br>본인이 요청하지 않았다면 무시하세요.
                    </p>
                  </td></tr>
                </table>
              </td></tr>
            </table>
        """.trimIndent()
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
        ${singleLine(email.inviterName)}님이 회원님을 HeyMoa의 ${singleLine(email.workspaceName)}에 초대했습니다.
        수락하면 바로 합류합니다.

        아래 주소를 열어 초대를 수락하세요.
        ${email.acceptUrl}

        이 링크는 ${expiresAtText(email)}에 만료됩니다.
        본인이 요청하지 않았다면 무시하세요.
        """.trimIndent()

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
}
