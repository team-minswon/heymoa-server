package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.dto.AgentMeetingRecordItem
import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.project.application.dto.KnowledgeSources
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import java.time.LocalDate

internal object McpRendering {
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

    fun revisionBy(itemId: String, found: KnowledgeSources) =
        found.taskRevisedBy[itemId]?.name ?: McpVocabulary.MEETING_APPROVAL

    fun taskState(status: KnowledgeTaskStatus?, assignee: ResolvedAssignee?, due: LocalDate?) = mapOf(
        "status" to status?.name,
        "assignee" to McpVocabulary.assignee(assignee),
        "due" to due?.toString(),
    )

    fun meetings(titles: Map<String, String>) = titles.entries.sortedBy { it.key }
        .map { (meetingId, title) -> mapOf("meetingId" to meetingId, "title" to title) }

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
