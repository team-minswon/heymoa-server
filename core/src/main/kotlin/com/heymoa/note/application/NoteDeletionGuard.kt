package com.heymoa.note.application

/** 노트를 지우기 전에 다른 도메인이 막을 자리. 막을 이유가 있으면 예외를 던진다. */
fun interface NoteDeletionGuard {
    fun check(noteId: String)
}
