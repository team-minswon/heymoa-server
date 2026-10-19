package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.application.dto.EndedMeetingHeader
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.RelationsCallback
import com.heymoa.analysis.application.dto.RelationsCallbackSelection
import com.heymoa.analysis.application.dto.SegmentSpeaker
import com.heymoa.proposal.domain.Proposal
import com.heymoa.shared.domain.MeetingAnalysisRegion
import java.time.Instant

/**
 * 회의 간 연결이 읽는 끝난 회의들. 노트 수와 상관없이 표마다 한 번씩(노트 id 묶음으로) 읽습니다. 순서는 노트 목록과 같은 시작
 * 기준(녹음이 실제로 시작된 시각, 없으면 첫 세션 시작, 그것도 없으면 만든 시각)의 최근 순입니다.
 */
interface EndedMeetingQueryDao {
    /** 원문과 자식 컬렉션을 읽지 않는 끝난 회의 목록입니다. */
    fun headers(
        projectId: String,
        noteIds: Set<String>?,
        afterStartedAt: Instant?,
        afterNoteId: String?,
        limit: Int,
        selectedIds: Collection<String>? = null,
    ): List<EndedMeetingHeader>

    /** 기존 요청 한 건씩 읽으며, 실패한 RELATIONS 결과의 앞 성공분을 찾을 때 사용합니다. */
    fun relationCallback(
        noteId: String,
        requestId: String?,
        beforeCreatedAt: Instant?,
        beforeRequestId: String?,
        region: MeetingAnalysisRegion = MeetingAnalysisRegion.RELATIONS,
    ): RelationsCallbackSelection?

    /** 이미 선택한 두 분석 원본을 한 번에 읽습니다. 새 callback을 탐색하지 않습니다. */
    fun selectedCallbacks(
        noteId: String,
        requestId: String?,
        summaryRequestId: String?,
    ): List<RelationsCallbackSelection>

    /** [noteId] 와 같은 프로젝트에서 그보다 먼저 시작해 끝난 노트 [limit] 개. */
    fun findBefore(noteId: String, limit: Int): List<EndedMeeting>

    /** 프로젝트의 끝난 노트 [limit] 개. */
    fun findInProject(projectId: String, limit: Int): List<EndedMeeting>

    /** 영향 회의 잠금 뒤 안건과 소속까지 현재 DB 판으로 다시 읽습니다. */
    fun findReconnectionInputs(projectId: String, noteIds: Collection<String>): List<EndedMeeting> =
        findInProject(projectId, Int.MAX_VALUE).filter { it.noteId in noteIds }

    /** RELATIONS 를 요청했고 callback 이 도착한 요청들. 노트마다 최근 순이고, 그런 요청이 없는 노트는 빠집니다. */
    fun findRelationsCallbacks(noteIds: Collection<String>): List<RelationsCallback>

    /** 출처가 삭제된 연결은 조립 시 양 끝을 검증하며, 독립 프로젝트 대상과 무관한 그룹은 보존합니다. */
    fun findLinkCallbacks(noteIds: Collection<String>): List<RelationsCallback> = findRelationsCallbacks(noteIds)

    /** 기존 callback의 정확한 끝점 역참조입니다. 의미 검색이나 최근 N개 후보로 대체하지 않습니다. */
    fun findLinkSourceNoteIds(projectId: String, noteId: String): List<String>

    fun findSummaryCallbacks(noteIds: Collection<String>): List<RelationsCallback>

    /** 관계가 가리킨 정확한 명제 판을 노트 범위 안에서 묶음 조회합니다. */
    fun findProposalRevisions(
        noteIds: Collection<String>,
        references: Collection<MeetingAnalysisReference>,
    ): Map<String, List<Proposal>>

    /** 발화 id 별 화자 라벨과 그 노트에서 사람이 붙인 이름. 라벨이 없는 발화는 빠집니다. */
    fun findSpeakers(segmentIds: Collection<String>): Map<String, SegmentSpeaker>
}
