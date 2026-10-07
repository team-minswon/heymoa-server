package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.ProposalRevisionHistoryProjection
import com.heymoa.proposal.application.dto.ProposalViewerProjection
import com.heymoa.shared.application.dto.ProposalRevisionProjection

interface ProposalViewerQueryDao {
    fun findAllByNoteId(noteId: String): ProposalViewerProjection

    fun findRevisions(noteId: String, proposalId: String): ProposalRevisionHistoryProjection?

    fun findRevisionsOfChange(changeId: Long): List<ProposalRevisionProjection>
}
