package com.heymoa.proposal.domain

import com.heymoa.shared.domain.CitationRole

/**
 * 판이 전사 줄을 인용한 것. `originChangeId` 는 인용을 더한 변경이라 판을 만든 변경과 다를 수 있다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다(APP-985). [id] 는 저장 전에는 null 이다.
 */
class ProposalCitation private constructor(
    val id: String?,
    val key: ProposalCitationKey,
    val originChangeId: Long,
    val metadata: String,
) {
    companion object {
        fun of(
            proposal: ProposalKey,
            transcriptSegmentId: String,
            role: CitationRole,
            originChangeId: Long,
            metadata: String,
        ): ProposalCitation = ProposalCitation(
            null,
            ProposalCitationKey(proposal, transcriptSegmentId, role),
            originChangeId,
            metadata,
        )

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(id: String, key: ProposalCitationKey, originChangeId: Long, metadata: String): ProposalCitation =
            ProposalCitation(id, key, originChangeId, metadata)
    }
}
