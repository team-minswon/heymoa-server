package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceGuest

interface WorkspaceGuestRepository {
    fun save(guest: WorkspaceGuest): WorkspaceGuest

    fun findById(guestId: String): WorkspaceGuest?

    fun findAllByIdIn(guestIds: Collection<String>): List<WorkspaceGuest>

    /**
     * 이 임시 참여자를 **잠그고** 읽는다. 연동과 삭제가 쓴다.
     *
     * 둘 다 마지막에 `workspace_guests` 행을 지우고, 그러면 그 사람의 참여 기록이 전부
     * `ON DELETE CASCADE` 로 함께 사라진다. 계획을 세운 뒤 지우기 전까지 잠그지 않으면,
     * 그 사이에 다른 요청이 이 사람을 새 회의에 넣고 먼저 커밋했을 때 **그 참여 기록이
     * 계획에 없는 채로 조용히 삭제된다** — 두 요청 모두 성공으로 답한다.
     *
     * 참여 기록을 더하는 쪽(`CreateNoteGuestParticipant`·`ReplaceNoteGuestParticipants`)도
     * 같은 행을 잠가야 이 직렬화가 성립한다.
     */
    fun findByIdForUpdate(guestId: String): WorkspaceGuest?

    fun findAllByWorkspaceIdAndIdIn(workspaceId: String, guestIds: Collection<String>): List<WorkspaceGuest>

    /**
     * 이 임시 참여자들을 **잠그고** 읽는다. 회의에 다는 쪽이 쓴다.
     *
     * [findByIdForUpdate]의 짝이다 — 지우는 쪽만 잠그면 직렬화가 안 되고, 다는 쪽이 먼저
     * 커밋한 참여 기록이 뒤이은 CASCADE 에 조용히 쓸려간다.
     */
    fun findAllByWorkspaceIdAndIdInForUpdate(workspaceId: String, guestIds: Collection<String>): List<WorkspaceGuest>

    fun delete(guest: WorkspaceGuest)
}
