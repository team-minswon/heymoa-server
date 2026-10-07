package com.heymoa.proposal.domain

import com.heymoa.proposal.domain.operation.CreateOperation

/**
 * 명제에 일어난 변경 하나. id 는 DB 시퀀스라 저장 순서가 곧 순서이고 피드 커서로 쓴다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다(APP-985). [id] 는 저장 전에는 null 이고 저장소의 `save` 가 돌려준 인스턴스에 채워진다.
 */
class ProposalChange private constructor(
    val id: Long?,
    val noteId: String,
    val runId: String,
    val operation: String,
    val sourceProposalId: String?,
    val sourceRevision: Long?,
    val metadata: String,
) {
    init {
        require((sourceProposalId == null) == (sourceRevision == null)) { "변경 전 명제와 판은 함께 있어야 합니다." }
    }

    companion object {
        fun create(noteId: String, runId: String, metadata: String): ProposalChange =
            ProposalChange(null, noteId, runId, CreateOperation.name, null, null, metadata)

        fun of(
            noteId: String,
            runId: String,
            operation: String,
            source: ProposalKey,
            metadata: String,
        ): ProposalChange = ProposalChange(null, noteId, runId, operation, source.proposalId, source.revision, metadata)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: Long,
            noteId: String,
            runId: String,
            operation: String,
            sourceProposalId: String?,
            sourceRevision: Long?,
            metadata: String,
        ): ProposalChange = ProposalChange(id, noteId, runId, operation, sourceProposalId, sourceRevision, metadata)
    }
}
