package com.heymoa.note.application

/** 삭제 트랜잭션 안에서, 원본 연결이 사라지기 전에 생존 영향 범위와 후처리 의도를 보관합니다. */
interface NoteDeletionReconnectionPort {
    fun capture(noteId: String, projectId: String, requestedBy: String)
}
