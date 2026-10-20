package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.ProposalRelationProjection
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEvent

interface RelationEventQueryDao {
    /** 연결을 연 사건을 순번순으로 제한 조회합니다. currentOnly=false는 과거와 현재를 함께 읽습니다. */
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

    /** 순번 [since] 뒤의 사건을 오래된 순으로 최대 [limit] 건 냅니다. */
    fun findAfter(noteId: String, since: Long, limit: Int): List<RelationEvent>

    /** 열고 닫는 사건만 오래된 순으로 냅니다. 이력으로만 남는 사건은 접기에 쓰이지 않아 읽지 않습니다. */
    fun findOpeningAndClosing(noteId: String): List<RelationEvent>

    fun existsByNoteId(noteId: String): Boolean

    /** [keys] 가운데 그 노트의 명제 이력에 있는 판입니다. */
    fun findExistingRevisions(noteId: String, keys: Collection<ProposalKey>): Set<ProposalKey>
}
