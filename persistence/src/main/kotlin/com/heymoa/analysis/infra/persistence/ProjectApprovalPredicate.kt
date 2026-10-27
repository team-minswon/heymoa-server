package com.heymoa.analysis.infra.persistence

import com.heymoa.shared.domain.ProposalKind

/** 회의록에 남는 항목과 프로젝트에 승인된 항목을 구분합니다. */
fun QMeetingReviewItemEntity.projectIncluded() = included.isTrue.and(
    kind.notIn(ProposalKind.DECISION, ProposalKind.ACTION_ITEM).or(projectSelected.isTrue),
)

/**
 * 회의록에만 남기고 프로젝트에 반영하지 않은 결정·할 일입니다(APP-1459). [projectIncluded] 와 겹치지 않습니다 — 둘을 합치면
 * 회의록 포함 항목 전부입니다.
 */
fun QMeetingReviewItemEntity.recordOnly() = included.isTrue
    .and(kind.`in`(ProposalKind.DECISION, ProposalKind.ACTION_ITEM))
    .and(projectSelected.isFalse)
