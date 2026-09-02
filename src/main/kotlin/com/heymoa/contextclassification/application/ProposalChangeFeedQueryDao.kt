package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ProposalChangeProjection

interface ProposalChangeFeedQueryDao {
    /** 커서(변경 id) 이후를 오래된 순으로 최대 [limit]건. 판도 인용도 남기지 않은 변경은 내지 않는다. */
    fun findChangesAfter(noteId: String, after: Long?, limit: Int): List<ProposalChangeProjection>
}
