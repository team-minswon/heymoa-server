package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.proposal.domain.ProposalKind
import java.time.LocalDate

data class ProjectKnowledgeItem(
    val reference: KnowledgeReference,
    val kind: ProposalKind,
    val content: String,
    val current: Boolean,
    val taskStatus: KnowledgeTaskStatus?,
    /** 할 일만 가진다. 회의 라벨은 조회 시점 화자 지정으로 풀린 모양이다. */
    val assignee: ResolvedAssignee?,
    val due: LocalDate?,
    val evidence: List<String>,
)
