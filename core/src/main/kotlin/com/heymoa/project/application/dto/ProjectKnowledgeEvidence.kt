package com.heymoa.project.application.dto

import com.heymoa.proposal.domain.ProposalKey

data class ProjectKnowledgeEvidence(
    val id: String,
    val noteId: String,
    val segmentId: String,
    val text: String,
    val originalProposalRef: ProposalKey?,
    /** 발화의 회의 축 시작 ms — 전사의 `atMs` 와 같다. 근거 조회만 채우고, 분석 요청에서 옮겨 온 근거는 모른다(`null`). */
    val atMs: Long? = null,
)
