package com.heymoa.note.application.dto

/**
 * 노트 응답에 등장하는 **계정 사용자**. 지금은 회의 시작자만 씁니다.
 *
 * 참여자도 같은 모양을 쓰던 시절이 있었습니다 — 시작자만 `userId`·`name`이던 때 web이 아바타
 * 이미지를 참여자 목록에서 같은 userId로 찾아 빌려 썼고, 시작자가 참여자가 아닌 회의에서는
 * 빌릴 데가 없어 이름 첫 글자로 떨어졌기 때문입니다. 같은 사람을 두 모양으로 내보내면 화면이
 * 그 차이를 메우게 됩니다.
 *
 * APP-490에서 참여자만 계정이 없을 수 있게 되어 [NoteParticipantInfo]로 갈랐습니다. 시작자는
 * 언제나 계정이라 여기에 nullable을 들이면 그쪽 계약이 거짓이 됩니다.
 */
data class NoteUserInfo(val userId: String, val name: String, val email: String, val image: String?)
