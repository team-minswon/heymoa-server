package com.heymoa.note.application

import com.heymoa.note.domain.Note
import java.time.Instant

interface NoteRepository {
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행에 바뀐 값을 반영한다. **돌려주는 것은 id 와 감사 시각이 채워진 새 인스턴스**이고
     * 넘긴 인스턴스는 바뀌지 않는다. 노트 모델은 변경 감지로 저장되지 않으니 상태를 바꾼 쪽이 이것을 부른다.
     */
    fun save(note: Note): Note

    /**
     * [save] 하고 flush 한 뒤 DB 가 저장한 그대로(타임스탬프 마이크로초 정밀도) 다시 읽어 돌려준다. 응답에 감사 시각을 싣고
     * 이어지는 조회와 같은 값이어야 하는 자리(회의 종료)가 쓴다. `@LastModifiedDate` 는 flush 때 갱신되고 메모리의 값은
     * 나노초라, 되읽지 않으면 직후 GET 과 달라질 수 있다.
     */
    fun saveAndRefresh(note: Note): Note

    /** 실제 세션·분석 요청이 없는 시작 전 행만 바꿉니다. 일반 save는 업무 날짜를 덮지 않습니다. */
    fun setBusinessTimeIfNotStarted(noteId: String, startedAt: Instant): Boolean

    fun findById(id: String): Note?

    fun findByIdForUpdate(id: String): Note?

    /** 이 워크스페이스에 남은 노트 하나(id 순). 워크스페이스 삭제가 하나씩 지운다(PRO-69). */
    fun findFirstIdByWorkspaceId(workspaceId: String): String?

    /** **id 순으로 잠근다.** 여러 회의를 한 번에 잡는 자리에서 순서가 엇갈리면 서로 물린다. */
    fun findAllByIdInForUpdate(ids: Collection<String>): List<Note>

    /**
     * 노트를 바꾸지 않고 노트를 범위로 쓰는 쓰기(에이전트 질문)가 id 순으로 `FOR SHARE` 로 잡는다(APP-1409). `FOR KEY SHARE` 로는
     * 모자란다 — 노트 삭제가 먼저 잡는 [findByIdForUpdate] 가 `FOR NO KEY UPDATE` 라 그것과 겹치지 않고, 삭제가 정리(커밋 전 질문을
     * 못 보는 조회)를 다 마친 뒤 행 DELETE 에서야 기다린다. 지워진 노트는 빠진 채 돌려준다.
     */
    fun lockAllForShare(ids: Collection<String>): Set<String>

    fun existsByProjectId(projectId: String): Boolean

    fun delete(note: Note)
}
