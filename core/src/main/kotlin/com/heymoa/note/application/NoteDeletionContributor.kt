package com.heymoa.note.application

/**
 * 노트를 지울 때 다른 도메인이 아웃박스 페이로드에 보탤 값을 내놓는 자리. 지우기 전, 같은 트랜잭션에서 부른다.
 * 요청 행은 노트와 함께 CASCADE 로 사라지므로 지운 뒤에는 모을 수 없다.
 */
fun interface NoteDeletionContributor {
    /** 이 노트의 분석 요청 식별자. ai 가 요청 ID 로만 찾는 행을 지우는 데 쓴다. */
    fun analysisRequestIds(noteId: String): List<String>
}
