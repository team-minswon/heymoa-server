package com.heymoa.note.application

import com.heymoa.note.domain.Note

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

    fun findById(id: String): Note?

    fun findByIdForUpdate(id: String): Note?

    /** 이 워크스페이스에 남은 노트 하나(id 순). 워크스페이스 삭제가 하나씩 지운다(PRO-69). */
    fun findFirstIdByWorkspaceId(workspaceId: String): String?

    /** **id 순으로 잠근다.** 여러 회의를 한 번에 잡는 자리에서 순서가 엇갈리면 서로 물린다. */
    fun findAllByIdInForUpdate(ids: Collection<String>): List<Note>

    fun existsByProjectId(projectId: String): Boolean

    fun delete(note: Note)
}
