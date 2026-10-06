package com.heymoa.proposal.application

import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEvent

interface RelationEventQueryDao {
    /** 순번 [since] 뒤의 사건을 오래된 순으로 최대 [limit] 건 냅니다. */
    fun findAfter(noteId: String, since: Long, limit: Int): List<RelationEvent>

    /** 열고 닫는 사건만 오래된 순으로 냅니다. 이력으로만 남는 사건은 접기에 쓰이지 않아 읽지 않습니다. */
    fun findOpeningAndClosing(noteId: String): List<RelationEvent>

    fun existsByNoteId(noteId: String): Boolean

    /** [keys] 가운데 그 노트의 명제 이력에 있는 판입니다. */
    fun findExistingRevisions(noteId: String, keys: Collection<ProposalKey>): Set<ProposalKey>
}
