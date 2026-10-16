package com.heymoa.note.domain

/**
 * 공유 메일 수신자 한 명의 발송 상태입니다. SES 발송 응답만으로 정합니다 — `SENT` 는 SES 가 받았다는 뜻이고, 받는 서버에서
 * 반송됐는지는 모릅니다.
 */
enum class NoteShareMailRecipientStatus {
    /** 아직 SES 에 넘기지 못했습니다. 큐가 다시 보냅니다. */
    PENDING,

    /** SES 가 받았습니다. */
    SENT,

    /** 보낼 수 없어 끝냈습니다(SES 가 받는 사람 탓으로 거절, 첨부 PDF 만료). 다시 보내지 않습니다. */
    FAILED,
}
