package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.domain.RelationOrigin
import jakarta.persistence.AttributeOverride
import jakarta.persistence.AttributeOverrides
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.Embedded

/** 병합으로 옮겨 온 관계의 원래 끝점의 JPA 임베디드 값이다. 열이 전부 비면 엔티티에서는 null 이다. */
@Embeddable
data class RelationOriginColumns(
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "proposalId", column = Column(name = "origin_source_proposal_id", length = 13)),
        AttributeOverride(name = "revision", column = Column(name = "origin_source_revision")),
    )
    val source: ProposalKeyColumns,
    @Embedded
    @AttributeOverrides(
        AttributeOverride(name = "proposalId", column = Column(name = "origin_target_proposal_id", length = 13)),
        AttributeOverride(name = "revision", column = Column(name = "origin_target_revision")),
    )
    val target: ProposalKeyColumns,
    @Column(name = "origin_kind", columnDefinition = "TEXT")
    val kind: String,
) {
    fun toDomain(): RelationOrigin = RelationOrigin(source.toDomain(), target.toDomain(), kind)

    companion object {
        fun from(origin: RelationOrigin): RelationOriginColumns = RelationOriginColumns(
            ProposalKeyColumns.from(origin.source),
            ProposalKeyColumns.from(origin.target),
            origin.kind,
        )
    }
}
