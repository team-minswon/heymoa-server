package com.heymoa.note.domain

/**
 * 공유 메일 수신자 한 명의 발송 상태입니다. SES 가 받았다(`ACCEPTED`)는 것은 전달됐다는 뜻이 아닙니다 — 최종 결과는 SES 이벤트가
 * 알려 줍니다(`NoteShareMailEventListener`).
 *
 * [rank] 가 큰 쪽으로만 옮겨 갑니다. SES 이벤트는 순서 없이 여러 번 올 수 있어, 늦게 온 `DELIVERY_DELAY` 가 이미 `DELIVERED` 인
 * 수신자를 되돌리지 못하게 합니다. 전달 뒤에 오는 반송·스팸 신고는 더 큰 값이라 덮어씁니다.
 */
enum class NoteShareMailRecipientStatus(private val rank: Int) {
    /** 아직 SES 에 넘기지 못했습니다. 큐가 다시 보냅니다. */
    PENDING(0),

    /** SES 가 받았습니다. 전달 여부는 아직 모릅니다. */
    ACCEPTED(1),

    /** 받는 서버가 잠시 거절해 SES 가 다시 보내는 중입니다. */
    DELAYED(2),

    /** 받는 메일 서버가 받았습니다. 받은편지함 도착·열람은 뜻하지 않습니다. */
    DELIVERED(3),

    /** SES 가 다시 보내다 포기했습니다(받은편지함이 가득 참 등). 나중에 다시 보내면 갈 수 있습니다. */
    SOFT_BOUNCED(4),

    /** 주소가 없거나 받기를 영구히 거절했습니다. 계정 단위 차단 목록에 있는 주소도 여기입니다. */
    BOUNCED(4),

    /** SES 가 접수 단계에서 거절했습니다(형식이 틀린 주소, 바이러스 등). 다시 보내지 않습니다. */
    FAILED(4),

    /** 받은 사람이 스팸으로 신고했습니다. */
    COMPLAINED(5),
    ;

    fun canMoveTo(next: NoteShareMailRecipientStatus): Boolean = next.rank > rank
}
