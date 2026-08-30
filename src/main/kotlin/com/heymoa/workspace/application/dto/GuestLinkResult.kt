package com.heymoa.workspace.application.dto

/**
 * 연동 미리보기와 실행이 **같은 모양**을 돌려준다 (APP-492).
 *
 * 미리보기는 「이렇게 될 것」이고 실행은 「이렇게 됐다」인데, 모양이 다르면 화면이 둘을 다르게
 * 그리게 되고 사람은 자기가 확인한 것과 일어난 일을 맞춰 볼 수 없다. **연동은 되돌릴 수
 * 없어서** 그 대조가 유일한 사후 확인이다.
 *
 * **건너뛰기가 없다** (V41). APP-492 는 양쪽이 서로 다른 화자에 붙어 있으면 그 회의를
 * 건너뛰고 임시 참여자를 남겼다 — 합치면 한 사람이 두 화자가 되는데
 * `uk_speaker_assignments_note_participant` 가 그것을 막았기 때문이다. V41 이 그 유니크를
 * 떼면서 건너뛸 이유가 사라졌고, 이제 **모든 회의가 합쳐지고 임시 참여자는 늘 사라진다.**
 */
data class GuestLinkResult(
    /** **정확한 전체 개수다.** 목록이 잘려도 이 값은 안 잘린다. */
    val changedNoteCount: Long,
    /** 최대 [MAX_LISTED_NOTES] 건. 잘렸는지는 개수와 크기를 비교하면 안다. */
    val changedNotes: List<GuestLinkNote>,
) {
    companion object {
        /**
         * ponytail: 목록 100건 고정, 커서 페이지네이션은 실제로 양이 문제되면 추가한다.
         * 알림 목록이 같은 모양이다 ([com.heymoa.notification.application.GetNotificationsService]).
         *
         * **개수는 절대 안 자른다.** 화면에 40건이 뜨는데 실제로 300건이 바뀌면 미리보기가
         * 미리보기 노릇을 안 한 것이고, 되돌리기를 안 만들기로 한 근거가 통째로 무너진다.
         */
        const val MAX_LISTED_NOTES = 100
    }
}

/** 연동이 건드릴 회의 하나. */
data class GuestLinkNote(val noteId: String, val title: String)
