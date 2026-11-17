package com.heymoa.proposal.domain

import com.heymoa.proposal.domain.operation.CreateOperation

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
