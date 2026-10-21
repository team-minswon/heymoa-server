package com.heymoa.shared.infra.email

import org.thymeleaf.context.Context

/**
 * 시스템 메일(초대, 앞으로 리마인더·자동 종료 안내)이 함께 쓰는 틀 `templates/email/layout.html` 의 값입니다(APP-1304).
 * 종류별 템플릿은 본문 자리만 채우고, 로고·버튼 하나·푸터·다크 모드·숨김 미리보기 문구는 레이아웃이 그립니다.
 * 사람이 시작한 회의 결과·공유 메일은 이 틀을 쓰지 않습니다.
 *
 * 레이아웃이 읽는 값은 [context] 가 넣는 것뿐입니다 — 홍보·재방문 권유 문구를 실을 자리를 두지 않습니다.
 */
object MailLayout {
    /** 시스템 메일 제목 접두어. 회의 결과·공유 메일 제목은 요청자가 정한 그대로입니다. */
    const val SUBJECT_PREFIX = "[HeyMoa] "

    const val REQUIRED_NOTICE = "서비스 이용에 필요한 안내라 수신 설정과 관계없이 보내는 메일입니다."
    const val UNSUBSCRIBE_LABEL = "이 종류의 메일 받지 않기"
    const val NO_REPLY_NOTICE = "발신 전용 주소라 회신을 받지 않습니다."

    fun context(preheader: String, actionLabel: String, actionUrl: String, footer: MailFooter): Context =
        Context().apply {
            setVariable("preheader", preheader)
            setVariable("actionLabel", actionLabel)
            setVariable("actionUrl", actionUrl)
            setVariable("unsubscribeUrl", (footer as? MailFooter.Optional)?.unsubscribeUrl)
            setVariable("requiredNotice", REQUIRED_NOTICE)
            setVariable("unsubscribeLabel", UNSUBSCRIBE_LABEL)
            setVariable("noReplyNotice", NO_REPLY_NOTICE)
        }

    /** 평문 본문 끝에 붙는 푸터. HTML 푸터와 같은 문구입니다. */
    fun textFooter(footer: MailFooter): String = when (footer) {
        MailFooter.Required -> "---\n$REQUIRED_NOTICE\n$NO_REPLY_NOTICE"
        is MailFooter.Optional -> "---\n$UNSUBSCRIBE_LABEL: ${footer.unsubscribeUrl}\n$NO_REPLY_NOTICE"
    }
}

/**
 * 필수 메일(초대)은 끌 수 없음을 적고 설정·수신거부 링크를 두지 않습니다 — 받는 사람이 가입자가 아닐 수 있습니다.
 * 선택 메일은 수신거부 링크 하나만 둡니다(알림 설정 링크는 I31). 수신거부 링크에는 UTM 을 붙이지 않습니다.
 */
sealed interface MailFooter {
    data object Required : MailFooter

    data class Optional(val unsubscribeUrl: String) : MailFooter
}
