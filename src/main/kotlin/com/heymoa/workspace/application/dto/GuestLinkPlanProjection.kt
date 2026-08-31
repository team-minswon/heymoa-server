package com.heymoa.workspace.application.dto

import com.querydsl.core.annotations.QueryProjection

/**
 * 연동이 회의 하나에서 무엇을 만나는가 (APP-492).
 *
 * **네 값을 한 번에 읽는다.** 회의마다 따로 물으면 회의 수만큼 왕복이 생기고, 무엇보다
 * 미리보기와 실행이 서로 다른 시점의 답을 보게 된다 — 연동은 되돌릴 수 없어서 사람이 본 것과
 * 일어난 일이 어긋나면 고칠 방법이 없다.
 */
data class GuestLinkPlanProjection @QueryProjection constructor(
    val noteId: String,
    val noteTitle: String,
    /** 이 회의에서 임시 참여자의 참여 기록. 주인만 바꾸면 화자 연결이 산다. */
    val guestParticipantId: String,
    /**
     * 그 참여 기록에 **화자가 하나라도 붙어 있나.**
     *
     * 라벨이 아니라 참/거짓이다. 쓰는 쪽이 「붙었나」만 보는데, V41 이 한 참여 기록에 화자
     * 여럿을 허용하면서 라벨로 들고 오면 **회의 하나가 여러 행으로 불어난다** — 그러면
     * 「바뀐 회의 수」가 부풀고 같은 회의를 두 번 처리한다.
     *
     * **발화 단위 지정도 화자로 센다.** 라벨은 없고 그 줄만 지정한 참여 기록을 지우면
     * 그 지정이 CASCADE 로 함께 사라진다.
     */
    val guestHasSpeaker: Boolean,
    /** 같은 회의에 이미 있는 그 계정의 참여 기록. 없으면 `null` — 그러면 병합이 아니라 전환이다. */
    val accountParticipantId: String?,
)
