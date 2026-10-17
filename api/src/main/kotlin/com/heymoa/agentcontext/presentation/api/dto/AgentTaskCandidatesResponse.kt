package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentCandidates
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.presentation.api.dto.ProjectTaskResponse

data class AgentTaskCandidatesResponse(
    val tasks: List<ProjectTaskResponse>,
    val nextCandidateIndex: Int?,
    val examinedThroughCandidateIndex: Int,
    /** 받은 후보 묶음의 소진이며 전체 의미 검색의 소진은 아닙니다. */
    val batchExhausted: Boolean,
) {
    companion object {
        fun from(result: AgentCandidates<ProjectTaskResult>) = AgentTaskCandidatesResponse(
            result.items.map(ProjectTaskResponse::from),
            result.nextCandidateIndex,
            result.examinedThroughCandidateIndex,
            result.batchExhausted,
        )
    }
}
