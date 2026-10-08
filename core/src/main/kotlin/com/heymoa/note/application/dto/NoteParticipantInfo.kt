package com.heymoa.note.application.dto

/**
 * 노트 응답에 참여자로 등장하는 사람. **계정이 없을 수 있습니다** (APP-490).
 *
 * [NoteUserInfo]와 갈라 둔 이유는 회의 시작자가 언제나 계정이라서입니다. 한 타입에 nullable을
 * 넣으면 시작자 쪽 계약이 거짓이 됩니다 — 「없을 수 있다」고 말해 놓고 실제로는 늘 있습니다.
 *
 * [name]은 계정 이름이거나 임시 참여자 이름이고 **언제나 채워집니다.** 화면이 둘을 가르는
 * 것은 [userId]의 유무입니다.
 */
data class NoteParticipantInfo(
    val participantId: String,
    val userId: String?,
    /**
     * 워크스페이스 임시 참여자 식별자. 계정 참여자면 `null`입니다.
     *
     * [participantId]는 그 회의 안에서만 뜻이 있어 **아직 이 회의에 없는** 임시 참여자를
     * 가리키지 못합니다. 참석자 후보 목록과 회의 참여자를 맞춰 보려면 이 값이 필요합니다.
     */
    val guestId: String?,
    val name: String,
    val email: String?,
    val image: String?,
)
