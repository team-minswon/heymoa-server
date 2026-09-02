package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ProposalRevisionHistoryProjection
import com.heymoa.contextclassification.application.dto.ProposalRevisionProjection
import com.heymoa.contextclassification.application.dto.ProposalViewerProjection

interface ProposalViewerQueryDao {
    fun findAllByNoteId(noteId: String): ProposalViewerProjection

    fun findRevisions(noteId: String, proposalId: String): ProposalRevisionHistoryProjection?

    fun findRevisionsOfChange(changeId: Long): List<ProposalRevisionProjection>
}
