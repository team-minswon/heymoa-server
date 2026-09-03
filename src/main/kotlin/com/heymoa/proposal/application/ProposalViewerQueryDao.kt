package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.ProposalRevisionHistoryProjection
import com.heymoa.proposal.application.dto.ProposalRevisionProjection
import com.heymoa.proposal.application.dto.ProposalViewerProjection

interface ProposalViewerQueryDao {
    fun findAllByNoteId(noteId: String): ProposalViewerProjection

    fun findRevisions(noteId: String, proposalId: String): ProposalRevisionHistoryProjection?

    fun findRevisionsOfChange(changeId: Long): List<ProposalRevisionProjection>
}
