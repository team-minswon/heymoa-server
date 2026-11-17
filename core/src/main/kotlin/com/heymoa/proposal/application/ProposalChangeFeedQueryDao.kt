package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.ProposalChangeProjection

interface ProposalChangeFeedQueryDao {
    fun findChangesAfter(noteId: String, after: Long?, limit: Int): List<ProposalChangeProjection>
}
