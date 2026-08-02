package com.heymoa.note.application.dto

/**
 * 노트 응답에 사람으로 등장하는 유저. 참여자와 회의 시작자가 **같은 모양**을 씁니다.
 *
 * 시작자만 `userId`·`name`이던 시절에는 web이 아바타 이미지를 참여자 목록에서 같은 userId로
 * 찾아 빌려 썼고, 시작자가 참여자가 아닌 회의에서는 빌릴 데가 없어 이름 첫 글자로 떨어졌습니다.
 * 같은 사람을 두 모양으로 내보내면 화면이 그 차이를 메우게 됩니다.
 */
data class NoteUserInfo(val userId: String, val name: String, val email: String, val image: String?)
