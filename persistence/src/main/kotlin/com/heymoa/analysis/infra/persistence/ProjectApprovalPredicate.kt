package com.heymoa.analysis.infra.persistence

import com.heymoa.shared.domain.ProposalKind

/** 회의록에 남는 항목과 프로젝트에 승인된 항목을 구분합니다. */
fun QMeetingReviewItemEntity.projectIncluded() = included.isTrue.and(
    kind.notIn(ProposalKind.DECISION, ProposalKind.ACTION_ITEM).or(projectSelected.isTrue),
)
