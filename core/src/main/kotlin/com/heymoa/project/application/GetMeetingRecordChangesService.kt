package com.heymoa.project.application

import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.project.application.dto.MeetingRecordChangesResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 승인 판 `since` 뒤에 승인된 회의록 전용 결정·할 일입니다(APP-1459). heymoa-ai 가 회의록 항목 색인을 따라잡을 때 씁니다.
 * 프로젝트에 반영된 항목은 지식 변경분([GetProjectKnowledgeChangesService])에 있어 두 축이 겹치지 않습니다.
 *
 * 권한·판 고정·이어 읽기는 지식 변경분과 같습니다 — 첫 쪽이 본 판에 고정되고, 그 사이 프로젝트 판이 오르면 충돌입니다.
 * 검토본은 승인 뒤 바뀌지 않아 「변경」은 승인 한 번뿐이고, 사라지는 길은 노트 삭제뿐이라 끝난 항목 목록이 없습니다.
 */
@Service
class GetMeetingRecordChangesService(
    private val read: ReadProjectKnowledgeHandler,
    private val dao: ProjectKnowledgeQueryDao,
    private val assignees: AssigneeHandler,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        since: Long,
        cursor: Pair<Long, String>?,
        limit: Int,
    ): MeetingRecordChangesResult {
        val project = read.requireProject(requestedBy, workspaceId, projectId, cursor?.first)
        val page = dao.meetingRecordChanges(projectId, since, cursor?.second, limit + 1).toKnowledgePage(limit) {
            it.itemId
        }
        // 한 프로젝트의 노트들은 한 워크스페이스라 노트마다 풀지 않고 한 번에 푼다
        val names = assignees.resolve(page.items.mapNotNull { it.assignee }, workspaceId)
        return MeetingRecordChangesResult(
            project.approvalVersion,
            page.items.map { MeetingRecordChangesResult.Item(it, it.assignee?.let(names::get)) },
            page.nextAfterId,
        )
    }
}
