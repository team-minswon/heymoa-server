package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingRelationsResult
import jakarta.validation.Valid

/** 판 2 RELATIONS 결과입니다. 프로젝트 대비만 싣습니다. 회의 안 관계는 관계 원장으로, 담당은 ITEM_ENRICHMENT 로 갑니다. */
data class MeetingPriorLinksResultRequest(
    val projectRelations: List<@Valid MeetingRelationsResultRequest.ProjectRelation>,
    val taskChanges: List<@Valid MeetingRelationsResultRequest.TaskChange>,
) {
    fun toResult() = MeetingRelationsResult(
        contexts = emptyList(),
        relations = emptyList(),
        projectRelations = projectRelations.map { it.toProjectRelation() },
        taskChanges = taskChanges.map { it.toTaskChange() },
    )
}
