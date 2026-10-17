package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalTranscriptSegmentProjection
import com.heymoa.agentcontext.application.dto.InternalTranscriptUpdateProjection
import java.time.Duration

interface InternalTranscriptSyncQueryDao {
    /**
     * 전사가 더 쌓일 수 있는 회의와 [endedWithin] 안에 끝난 회의.
     *
     * `meeting_status`만 보면 안 된다 — 만료된 READY 세션을 둔 노트가 `IN_PROGRESS`로 무기한 남는다.
     * 열린 세션이 `ACTIVE`이거나 미만료 `READY`인 것만 후보다.
     *
     * [followedNoteIds] 는 이 조건과 상관없이 싣는다. 소비자가 아직 경계를 못 받은 회의라,
     * 녹음을 멈췄는지 끝났는지를 목록 한 번으로 알게 한다 (APP-710).
     */
    fun findActiveAndRecentlyEnded(
        endedWithin: Duration,
        followedNoteIds: Collection<String>,
    ): List<InternalTranscriptUpdateProjection>

    /** `after` 이후를 `sequence` 오름차순으로. 화면용 조회(`started_at_ms` 정렬)를 재사용하지 않는다. */
    fun findSegmentsAfter(
        noteId: String,
        after: Long,
        limit: Int,
        throughSequence: Long? = null,
    ): List<InternalTranscriptSegmentProjection>

    /** 호출자가 개수를 제한한 전사 ID만 읽습니다. */
    fun findSegmentsByIds(noteId: String, segmentIds: Collection<String>): List<InternalTranscriptSegmentProjection>

    /** 노트가 없으면 `null`. 확정 발화가 없으면 `maxSequence`는 `0`이다. */
    fun findUpdate(noteId: String): InternalTranscriptUpdateProjection?
}
