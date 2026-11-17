package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.ProposalRelationProjection
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEvent

interface RelationEventQueryDao {
    fun touching(
        noteId: String,
        proposalIds: Collection<String>,
        outgoing: Boolean,
        incoming: Boolean,
        kinds: Collection<String>,
        currentOnly: Boolean,
        afterSequence: Long,
        limit: Int,
    ): List<ProposalRelationProjection>

    fun findAfter(noteId: String, since: Long, limit: Int): List<RelationEvent>

    fun findOpeningAndClosing(noteId: String): List<RelationEvent>

    fun existsByNoteId(noteId: String): Boolean

    fun findExistingRevisions(noteId: String, keys: Collection<ProposalKey>): Set<ProposalKey>
}
