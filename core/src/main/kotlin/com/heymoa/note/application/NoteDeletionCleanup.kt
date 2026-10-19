package com.heymoa.note.application

/** 프로젝트와 회의를 잠근 삭제 트랜잭션에서, 다른 도메인의 회의 참조를 정리합니다. */
fun interface NoteDeletionCleanup {
    fun deleteReferences(noteId: String, projectId: String, requestedBy: String)
}
