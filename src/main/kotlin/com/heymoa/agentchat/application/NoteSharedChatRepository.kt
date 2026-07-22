package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.NoteSharedChat

interface NoteSharedChatRepository {
    fun save(chat: NoteSharedChat): NoteSharedChat

    fun findById(id: String): NoteSharedChat?

    fun findByNoteId(noteId: String): NoteSharedChat?

    /** 잠금 획득/해제 경합을 직렬화하는 행 비관적 락(PESSIMISTIC_WRITE) 조회. */
    fun findByNoteIdForUpdate(noteId: String): NoteSharedChat?

    /** 해제 경로용 행 비관적 락 조회 — 만료 후 재획득한 잠금을 덮어쓰지 않도록 직렬화한다. */
    fun findByIdForUpdate(id: String): NoteSharedChat?
}
