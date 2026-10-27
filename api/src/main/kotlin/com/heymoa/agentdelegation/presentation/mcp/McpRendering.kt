package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.dto.AgentMeetingRecordItem
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.project.application.dto.KnowledgeSources
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import java.time.LocalDate

/**
 * 여러 도구 묶음이 같은 모양으로 내는 결과 조각. 같은 항목이 목록 도구와 `search`(APP-1463)에서 다른 모양으로 나가면 에이전트가
 * 둘을 같은 것으로 잇지 못한다.
 */
internal object McpRendering {
    /** 프로젝트 기억 항목 하나. `list_project_items`·`get_project_item`·`search` 가 같이 쓴다. */
    fun knowledgeItem(item: ProjectKnowledgeItem, projectId: String, found: KnowledgeSources) = buildMap<String, Any?> {
        put("itemId", item.reference.itemId)
        put("revision", item.reference.revision)
        put("kind", item.kind.name)
        put("content", item.content)
        put("current", item.current)
        if (item.kind == ProposalKind.ACTION_ITEM) put("task", taskState(item.taskStatus, item.assignee, item.due))
        put("trust", McpVocabulary.REVIEWED)
        put(
            "source",
            mapOf(
                "projectId" to projectId,
                "meetingIds" to found.itemMeetings[item.reference.itemId].orEmpty(),
                "revisionBy" to revisionBy(item.reference.itemId, found),
            ),
        )
    }

    /**
     * 지금 판을 쓴 쪽. 노드는 동결된 확정본이라 늘 회의 승인이고, 할 일만 멤버·에이전트 채팅·외부 에이전트가 고칠 수 있다
     * (APP-1461 — 전에는 셋을 모두 `MEMBER` 로 냈다).
     */
    fun revisionBy(itemId: String, found: KnowledgeSources) =
        found.taskRevisedBy[itemId]?.name ?: McpVocabulary.MEETING_APPROVAL

    fun taskState(status: KnowledgeTaskStatus?, assignee: ResolvedAssignee?, due: LocalDate?) = mapOf(
        "status" to status?.name,
        "assignee" to McpVocabulary.assignee(assignee),
        "due" to due?.toString(),
    )

    /** 결과가 가리킨 회의의 제목 표. ID 순이다. */
    fun meetings(titles: Map<String, String>) = titles.entries.sortedBy { it.key }
        .map { (meetingId, title) -> mapOf("meetingId" to meetingId, "title" to title) }

    /** 승인된 회의록 항목 하나. `get_meeting_record`·`search` 가 같이 쓴다. */
    fun recordItem(record: AgentMeetingRecordItem, meetingId: String): Map<String, Any?> {
        val item = record.item
        return buildMap {
            put("itemId", item.itemId)
            put("revision", item.revision)
            put("kind", item.kind.name)
            put("content", item.content)
            put("inProject", record.inProject)
            put("projectItemId", record.projectItemId)
            if (MeetingReviewItem.acceptsAssignee(item.kind)) {
                put("assignee", McpVocabulary.assignee(record.assignee))
                put("due", item.due?.toString())
            }
            put("edited", item.edited)
            put("trust", McpVocabulary.REVIEWED)
            put("source", mapOf("meetingId" to meetingId, "revisionBy" to McpVocabulary.MEETING_APPROVAL))
            put(
                "evidence",
                record.evidence.map { mapOf("segmentId" to it.segmentId, "atMs" to it.atMs, "role" to it.role.name) },
            )
        }
    }
}
