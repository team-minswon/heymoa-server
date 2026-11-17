package com.heymoa.note.application

import com.heymoa.note.domain.Note
import java.time.Instant

interface NoteRepository {
    /** 돌려주는 것은 id 와 감사 시각이 채워진 새 인스턴스이고 넘긴 인스턴스는 바뀌지 않습니다. 변경 감지로 저장되지 않으니 상태를 바꾼 쪽이 부릅니다. */
    fun save(note: Note): Note

    /** `@LastModifiedDate` 는 flush 때 갱신되고 메모리 값은 나노초라, DB 정밀도(마이크로초)로 되읽어 직후 GET 과 같은 값을 돌려줍니다. */
    fun saveAndRefresh(note: Note): Note

    fun setBusinessTimeIfNotStarted(noteId: String, startedAt: Instant): Boolean

    fun findById(id: String): Note?

    fun findByIdForUpdate(id: String): Note?

    fun findFirstIdByWorkspaceId(workspaceId: String): String?

    fun findAllByIdInForUpdate(ids: Collection<String>): List<Note>

    /** `FOR KEY SHARE` 로는 모자랍니다 — 노트 삭제의 `FOR NO KEY UPDATE` 와 겹치지 않아 삭제를 막지 못합니다. 지워진 노트는 빠집니다. */
    fun lockAllForShare(ids: Collection<String>): Set<String>

    fun existsByProjectId(projectId: String): Boolean

    fun delete(note: Note)
}
