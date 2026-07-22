package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.NoteSharedChat

interface NoteSharedChatRepository {
    fun save(chat: NoteSharedChat): NoteSharedChat

    fun findById(id: String): NoteSharedChat?

    fun findByNoteId(noteId: String): NoteSharedChat?

    /** 잠금 획득/해제 경합을 직렬화하는 행 비관적 락(PESSIMISTIC_WRITE) 조회. */
    fun findByNoteIdForUpdate(noteId: String): NoteSharedChat?
}
