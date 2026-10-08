package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.GuestLinkResult

/**
 * 연동 미리보기와 실행의 **공통 응답**.
 *
 * 미리보기는 「이렇게 될 것」이고 실행은 「이렇게 됐다」다. 모양을 같게 둔 것은 사람이 확인한
 * 것과 일어난 일을 맞춰 볼 수 있어야 하기 때문이다 — 연동은 되돌릴 수 없어 그 대조가 유일한
 * 사후 확인이다. 그래서 **실행 응답도 미리보기 숫자를 그대로 쓰지 않고 다시 판정한 값**이다.
 *
 * **건너뛰는 회의가 없다** (V41). 임시 참여자는 연동이 성공하면 늘 사라지므로 그 사실을
 * 따로 실어 보내지 않는다.
 */
data class GuestLinkResponse(
    /** 정확한 전체 개수. 목록이 잘려도 이 값은 안 잘린다. */
    val changedNoteCount: Long,
    /** 최대 100건. 개수와 길이가 다르면 잘린 것이다. */
    val changedNotes: List<GuestLinkNoteResponse>,
) {
    data class GuestLinkNoteResponse(val noteId: String, val title: String)

    companion object {
        fun from(result: GuestLinkResult) = GuestLinkResponse(
            changedNoteCount = result.changedNoteCount,
            changedNotes = result.changedNotes.map { GuestLinkNoteResponse(it.noteId, it.title) },
        )
    }
}
