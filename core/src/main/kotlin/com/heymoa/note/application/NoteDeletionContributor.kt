package com.heymoa.note.application

/** 노트를 지우기 전 같은 트랜잭션에서 부릅니다. 요청 행은 노트와 함께 CASCADE 로 사라져 지운 뒤에는 모을 수 없습니다. */
fun interface NoteDeletionContributor {
    fun analysisRequestIds(noteId: String): List<String>
}
