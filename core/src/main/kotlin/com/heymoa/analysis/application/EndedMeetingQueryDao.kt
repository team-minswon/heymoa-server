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

interface EndedMeetingQueryDao {
    fun headers(
        projectId: String,
        noteIds: Set<String>?,
        afterStartedAt: Instant?,
        afterNoteId: String?,
        limit: Int,
        selectedIds: Collection<String>? = null,
    ): List<EndedMeetingHeader>

    fun relationCallback(
        noteId: String,
        requestId: String?,
        beforeCreatedAt: Instant?,
        beforeRequestId: String?,
        region: MeetingAnalysisRegion = MeetingAnalysisRegion.RELATIONS,
    ): RelationsCallbackSelection?

    fun selectedCallbacks(
        noteId: String,
        requestId: String?,
        summaryRequestId: String?,
    ): List<RelationsCallbackSelection>

    fun findBefore(noteId: String, limit: Int): List<EndedMeeting>

    fun findInProject(projectId: String, limit: Int): List<EndedMeeting>

    fun findReconnectionInputs(projectId: String, noteIds: Collection<String>): List<EndedMeeting> =
        findInProject(projectId, Int.MAX_VALUE).filter { it.noteId in noteIds }

    fun findRelationsCallbacks(noteIds: Collection<String>): List<RelationsCallback>

    fun findLinkCallbacks(noteIds: Collection<String>): List<RelationsCallback> = findRelationsCallbacks(noteIds)

    fun findLinkSourceNoteIds(projectId: String, noteId: String): List<String>

    fun findSummaryCallbacks(noteIds: Collection<String>): List<RelationsCallback>

    fun findProposalRevisions(
        noteIds: Collection<String>,
        references: Collection<MeetingAnalysisReference>,
    ): Map<String, List<Proposal>>

    fun findSpeakers(segmentIds: Collection<String>): Map<String, SegmentSpeaker>
}
