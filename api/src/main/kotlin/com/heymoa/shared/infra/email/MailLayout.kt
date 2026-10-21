package com.heymoa.shared.infra.email

import org.thymeleaf.context.Context

/**
 * 시스템 메일(초대, 앞으로 리마인더·자동 종료 안내)이 함께 쓰는 틀 `templates/email/layout.html` 의 값입니다(APP-1304).
 * 종류별 템플릿은 본문 자리만 채우고, 로고·버튼 하나·버튼 아래 한 문장·푸터·다크 모드·숨김 미리보기 문구는 레이아웃이 그립니다.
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

    /** 버튼 아래 문장과 푸터 종류 설명의 길이 상한. 한 문장 안내면 충분하고, 넘으면 홍보 자리가 됩니다(APP-1323). */
    const val SHORT_NOTICE_MAX_LENGTH = 60

    /**
     * [afterAction] 은 버튼 아래 흐린 글씨 한 문장입니다(예: 자동 종료 안내의 「종료된 회의에는 이어서 녹음할 수 없습니다.」).
     * 없으면 자리 자체를 그리지 않습니다.
     */
    fun context(
        preheader: String,
        actionLabel: String,
        actionUrl: String,
        footer: MailFooter,
        afterAction: String? = null,
    ): Context {
        afterAction?.let { requireOneSentence(it, "afterAction") }
        return Context().apply {
            setVariable("preheader", preheader)
            setVariable("actionLabel", actionLabel)
            setVariable("actionUrl", actionUrl)
            setVariable("afterAction", afterAction)
            setVariable("unsubscribeUrl", (footer as? MailFooter.Optional)?.unsubscribeUrl)
            setVariable("footerKindNotice", (footer as? MailFooter.Optional)?.kindNotice)
            setVariable("requiredNotice", REQUIRED_NOTICE)
            setVariable("unsubscribeLabel", UNSUBSCRIBE_LABEL)
            setVariable("noReplyNotice", NO_REPLY_NOTICE)
        }
    }

    /** 평문 본문 끝에 붙는 푸터. HTML 푸터와 같은 문구·같은 순서입니다. */
    fun textFooter(footer: MailFooter): String = when (footer) {
        MailFooter.Required -> "---\n$REQUIRED_NOTICE\n$NO_REPLY_NOTICE"

        is MailFooter.Optional ->
            "---\n${footer.kindNotice}\n$NO_REPLY_NOTICE\n$UNSUBSCRIBE_LABEL: ${footer.unsubscribeUrl}"
    }

    /** 줄바꿈 없이, 문장 끝 부호가 끝에 하나뿐인 짧은 한 문장. 종류별 메일 코드가 넘기는 상수라 어기면 코드 버그입니다. */
    internal fun requireOneSentence(value: String, name: String) {
        require(value.isNotBlank() && value.length <= SHORT_NOTICE_MAX_LENGTH) {
            "$name 은 ${SHORT_NOTICE_MAX_LENGTH}자 이하 한 문장이어야 합니다: $value"
        }
        require(value.none { it == '\n' || it == '\r' }) { "$name 에 줄바꿈이 있습니다" }
        require(!SENTENCE_END.containsMatchIn(value.trimEnd().dropLast(1))) {
            "$name 은 한 문장이어야 합니다: $value"
        }
    }

    private val SENTENCE_END = Regex("""[.!?。]""")
}

/**
 * 필수 메일(초대)은 끌 수 없음을 적고 설정·수신거부 링크를 두지 않습니다 — 받는 사람이 가입자가 아닐 수 있습니다.
 * 선택 메일은 무슨 메일인지 한 문장([kindNotice], 예: 「중지된 회의를 알려 드리는 HeyMoa 메일입니다.」)과 수신거부 링크 하나를
 * 둡니다(알림 설정 링크는 I31). 수신거부 링크에는 UTM 을 붙이지 않습니다.
 */
sealed interface MailFooter {
    data object Required : MailFooter

    data class Optional(val unsubscribeUrl: String, val kindNotice: String) : MailFooter {
        init {
            MailLayout.requireOneSentence(kindNotice, "kindNotice")
        }
    }
}
