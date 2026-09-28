package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Note
import com.heymoa.transcription.domain.TranscriptionSession

data class LockedNoteSession(val note: Note, val session: TranscriptionSession)

/**
 * 회의 행 → 세션 행 순서로 잠근다. 세션을 잠그는 경로는 전부 이 순서라야 워치독·복구·발화 저장이 서로 물리지 않는다.
 *
 * 잠그기 전에는 세션의 회의 id 만 읽는다. 엔티티를 먼저 실으면 잠근 뒤 재조회가 영속성 컨텍스트의 옛 스냅샷을 돌려줘, 그 사이
 * 닫힌 세션을 옛 상태로 덮는다. [noteId] 를 이미 알면 넘긴다. 행이 없으면 null.
 */
fun TranscriptionSessionRepository.lockNoteThenSession(
    notes: NoteRepository,
    sessionId: String,
    noteId: String? = null,
): LockedNoteSession? {
    val note = notes.findByIdForUpdate(noteId ?: findNoteIdById(sessionId) ?: return null) ?: return null
    val session = findByIdForUpdate(sessionId) ?: return null
    return LockedNoteSession(note, session)
}
