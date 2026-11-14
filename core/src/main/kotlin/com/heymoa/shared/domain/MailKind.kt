package com.heymoa.shared.domain

/** 나가는 메일의 종류입니다. 발송 로그와 지표의 `kind` 이고, 종류마다 본문을 그리는 `EmailContent` 가 하나 있습니다. */
enum class MailKind {
    INVITATION,
    NOTE_RESULT,

    /** 사용자가 회의록 PDF 를 첨부해 직접 고른 주소로 보내는 메일입니다. */
    NOTE_SHARE,

    /** 중지한 회의마다 한 통 가는 리마인더(PRO-67 I17). 선택 메일이다 */
    PAUSED_MEETING_REMINDER,

    /** 시스템이 중지된 회의를 자동으로 종료했다는 안내(PRO-67 I30). 선택 메일이고 리마인더와 한 설정 항목이다 */
    MEETING_AUTO_END_NOTICE,

    /** 운영자가 문의에 답변을 등록했다는 안내(APP-1398). 선택 메일이고 기본 켜짐이다 */
    INQUIRY_ANSWERED,

    /** 워크스페이스가 삭제됐다는 안내(PRO-69). 멤버 전원에게 가는 필수 메일이다 */
    WORKSPACE_DELETED,

    /** 탈퇴한 관리자에게서 관리자를 넘겨받았다는 안내(PRO-69). 필수 메일이다 */
    WORKSPACE_ADMIN_TRANSFERRED,

    /** 광고성 정보 수신에 동의·철회했다는 확인(APP-1392, 정보통신망법 제50조). 광고가 아닌 필수 안내다 */
    MARKETING_CONSENT_CHANGED,

    /** 가입한 사람에게 가입과 떨어진 평일 아침에 한 번 가는 첫 회의 안내(PRO-73). 정보성이고 `utm_campaign` 은 `first-meeting-guide` 다 */
    FIRST_MEETING_GUIDE,

    /** 결제 시도 하나가 승인 확정돼 Pro 권한이 생겼다는 안내(APP-1560). 결제자에게 가는 거래 안내라 끌 수 없는 필수 메일이다 */
    PAYMENT_COMPLETED,

    /** 결제 하나의 환불이 성공 확정됐다는 안내(APP-1560). 원인(문의 환불·대사·자동 취소)을 가리지 않고 결제자에게 가는 필수 메일이다 */
    PAYMENT_REFUNDED,

    /** 결과 확인이 지연되던 첫 구매가 승인되지 않은 것으로 확정됐다는 안내(APP-1600). 결제자에게 가는 거래 안내라 끌 수 없는 필수 메일이다 */
    PAYMENT_NOT_APPROVED,

    /** 갱신 결제가 승인되지 않아 미납 유예가 시작됐다는 안내(APP-1623). 그 공간 ADMIN 마다 가는 필수 메일이고 유예 끝까지 카드 재등록을 권한다 */
    PAYMENT_DECLINED,
    ;

    /**
     * 메일 링크의 `utm_campaign` 값입니다. 소문자에 낱말 사이는 `-` — docs `analytics-and-search.md` 4절의 UTM 규칙을 따르고,
     * 이 프로젝트의 메일 종류 이름(밑줄)과 다르게 씁니다(PRO-67 risks 의 「`utm_campaign` 값 규칙」, APP-1304 에서 하이픈으로 정함).
     */
    val utmCampaign: String get() = name.lowercase().replace('_', '-')
}
