package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.domain.RelationEvent

/** 지금 열린 회의 안 관계입니다. 끝점의 판은 관계를 연 판정 당시의 판이고, 화면은 `proposalId` 로 명제에 붙입니다. */
data class NoteRelationsResponse(val relations: List<Relation>) {
    data class Relation(
        val source: RelationEndpointResponse,
        val target: RelationEndpointResponse,
        val kind: String,
        val label: String,
    )

    companion object {
        fun from(open: List<RelationEvent>) = NoteRelationsResponse(
            open.map {
                Relation(
                    RelationEndpointResponse.from(it.source),
                    RelationEndpointResponse.from(it.target),
                    it.kind,
                    it.label,
                )
            },
        )
    }
}
