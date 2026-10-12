package com.heymoa.note.application

import com.heymoa.note.application.dto.EndedNoteProjection
import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.application.dto.NoteListPage
import com.heymoa.note.application.dto.NoteParticipantProjection
import com.heymoa.note.application.dto.NoteTimingSnapshot
import java.time.Instant

interface NoteQueryDao {
    /** [limit] 이 null 이면 [after] 뒤의 전건(커서도 없으면 처음부터). 정렬은 DB 가 한다 — 참여자·녹음 지표는 자른 쪽에만 붙인다. */
    fun findPageByProjectId(projectId: String, limit: Int? = null, after: NoteListCursor? = null): NoteListPage

    fun findPageByWorkspaceId(workspaceId: String, limit: Int? = null, after: NoteListCursor? = null): NoteListPage

    fun findTimingSnapshotByNoteId(noteId: String): NoteTimingSnapshot

    /** 여러 노트의 시각·녹음 길이를 목록과 같은 계산으로. 녹음 세션이 없는 노트는 결과에 없다 — [NoteTimingSnapshot.EMPTY] 다. */
    fun findTimingSnapshotsByNoteIds(noteIds: List<String>): Map<String, NoteTimingSnapshot>

    fun findParticipantsByNoteIds(noteIds: List<String>): List<NoteParticipantProjection>

    /**
     * [noteId] 와 같은 프로젝트에서 그보다 먼저 시작해 끝난 노트. 최근 순으로 [limit] 개입니다. 시작 시각은 노트 목록과 같은
     * 기준(녹음이 실제로 시작된 시각, 없으면 첫 세션 시작, 그것도 없으면 만든 시각)입니다.
     */
    fun findEndedBefore(noteId: String, limit: Int): List<EndedNoteProjection>
}
