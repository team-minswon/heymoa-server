package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteListCursor
import com.heymoa.note.application.dto.NoteListPage
import com.heymoa.note.application.dto.NoteParticipantProjection
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

interface NoteQueryDao {
    /**
     * [limit] 이 null 이면 [after] 뒤의 전건(커서도 없으면 처음부터). 정렬은 DB 가 한다 — 참여자·녹음 지표는 자른 쪽에만 붙인다.
     * [meetingStatus] 를 주면 그 상태의 노트만이고, **쪽을 자르기 전에** DB 에서 거른다.
     */
    fun findPageByProjectId(
        projectId: String,
        limit: Int? = null,
        after: NoteListCursor? = null,
        meetingStatus: MeetingStatus? = null,
    ): NoteListPage

    fun findPageByWorkspaceId(
        workspaceId: String,
        limit: Int? = null,
        after: NoteListCursor? = null,
        meetingStatus: MeetingStatus? = null,
    ): NoteListPage

    fun findTimingSnapshotByNoteId(noteId: String): NoteTimingSnapshot

    /** 여러 노트의 시각·녹음 길이를 목록과 같은 계산으로. 녹음 세션이 없는 노트는 결과에 없다 — [NoteTimingSnapshot.EMPTY] 다. */
    fun findTimingSnapshotsByNoteIds(noteIds: List<String>): Map<String, NoteTimingSnapshot>

    fun findParticipantsByNoteIds(
        noteIds: List<String>,
        participantIds: Collection<String>? = null,
    ): List<NoteParticipantProjection>
}
