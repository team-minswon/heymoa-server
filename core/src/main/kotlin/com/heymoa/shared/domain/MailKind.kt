package com.heymoa.shared.domain

/** 나가는 메일의 종류입니다. 발송 로그와 지표의 `kind` 이고, 종류마다 본문을 그리는 `EmailContent` 가 하나 있습니다. */
enum class MailKind {
    INVITATION,
    NOTE_RESULT,

    /** 사용자가 회의록 PDF 를 첨부해 직접 고른 주소로 보내는 메일입니다. */
    NOTE_SHARE,
    ;

    /**
     * 메일 링크의 `utm_campaign` 값입니다. 소문자에 낱말 사이는 `-` — docs `analytics-and-search.md` 4절의 UTM 규칙을 따르고,
     * 이 프로젝트의 메일 종류 이름(밑줄)과 다르게 씁니다(PRO-67 risks 의 「`utm_campaign` 값 규칙」, APP-1304 에서 하이픈으로 정함).
     */
    val utmCampaign: String get() = name.lowercase().replace('_', '-')
}
