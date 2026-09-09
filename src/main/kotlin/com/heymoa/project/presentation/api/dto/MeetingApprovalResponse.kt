package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.domain.KnowledgeReference

data class MeetingApprovalResponse(
    val approvalVersion: Long,
    val items: List<Item>,
    val relationIds: List<String>,
    val evidenceIds: List<String>,
) {
    data class Item(val review: Reference, val approved: Reference)
    data class Reference(val itemId: String, val revision: Long)

    companion object {
        fun from(result: MeetingApprovalResult) = MeetingApprovalResponse(
            result.approvalVersion,
            result.items.map { Item(reference(it.review), reference(it.approved)) },
            result.relationIds,
            result.evidenceIds,
        )

        private fun reference(value: KnowledgeReference) = Reference(value.itemId, value.revision)
    }
}
