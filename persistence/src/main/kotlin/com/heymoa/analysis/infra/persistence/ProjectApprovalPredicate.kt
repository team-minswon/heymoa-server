package com.heymoa.analysis.infra.persistence

import com.heymoa.shared.domain.ProposalKind

fun QMeetingReviewItemEntity.projectIncluded() = included.isTrue.and(
    kind.notIn(ProposalKind.DECISION, ProposalKind.ACTION_ITEM).or(projectSelected.isTrue),
)

fun QMeetingReviewItemEntity.recordOnly() = included.isTrue
    .and(kind.`in`(ProposalKind.DECISION, ProposalKind.ACTION_ITEM))
    .and(projectSelected.isFalse)
