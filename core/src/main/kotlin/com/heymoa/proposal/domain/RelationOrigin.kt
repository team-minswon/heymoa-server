package com.heymoa.proposal.domain

import jakarta.persistence.AttributeOverride
import jakarta.persistence.AttributeOverrides
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.Embedded

/** 병합으로 옮겨 온 관계의 원래 끝점입니다. 기록으로만 담고 대조하지 않습니다. */
@Embeddable
data class RelationOrigin(
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "proposalId", column = Column(name = "origin_source_proposal_id", length = 13)),
        AttributeOverride(name = "revision", column = Column(name = "origin_source_revision")),
    )
    val source: ProposalKey,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "proposalId", column = Column(name = "origin_target_proposal_id", length = 13)),
        AttributeOverride(name = "revision", column = Column(name = "origin_target_revision")),
    )
    val target: ProposalKey,
    @Column(name = "origin_kind", columnDefinition = "TEXT")
    val kind: String,
)
