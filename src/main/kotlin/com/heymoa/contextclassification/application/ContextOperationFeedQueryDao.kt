package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextCandidateOperationProjection
import com.heymoa.contextclassification.application.dto.ContextOperationCursor

interface ContextOperationFeedQueryDao {
    /**
     * 커서 이후의 operation 을 오래된 순으로 최대 [limit]건 돌려준다. [after] 가 null 이면
     * 처음부터다. revision 도 추가 근거도 없는 operation(중복 REAFFIRM 재전송)은 색인에
     * 실을 것이 없어 행을 내지 않는다.
     */
    fun findOperationsAfter(
        noteId: String,
        after: ContextOperationCursor?,
        limit: Int,
    ): List<ContextCandidateOperationProjection>
}
