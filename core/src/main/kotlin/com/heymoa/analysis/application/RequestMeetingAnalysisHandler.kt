package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.diarization.application.DiarizationViewQueryDao
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.ResolveMeetingAnalysisRequesterHandler
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.infra.AnalysisRequestMetrics
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class RequestMeetingAnalysisHandler(
    private val notes: NoteRepository,
    private val legacy: AnalysisJobQueryDao,
    private val requests: MeetingAnalysisRequestRepository,
    private val diarizations: DiarizationViewQueryDao,
    private val input: CheckMeetingAnalysisInputHandler,
    private val capture: CaptureMeetingAnalysisRequestHandler,
    private val requesters: ResolveMeetingAnalysisRequesterHandler,
    private val metrics: AnalysisRequestMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun request(noteId: String): String? {
        val note = notes.findById(noteId) ?: return null
        if (note.meetingStatus != MeetingStatus.ENDED) return decline(noteId, "NOT_ENDED", quiet = true)
        if (legacy.findLatestResultByNoteId(noteId) != null) return decline(noteId, "LEGACY_RESULT", quiet = true)
        if (requests.findLatestByNoteId(noteId) != null) return decline(noteId, "ALREADY_REQUESTED", quiet = true)
        input.pending(noteId)?.let {
            return decline(
                noteId,
                it.reason,
                quiet = it.reason == CheckMeetingAnalysisInputHandler.UNSEALED_SESSION,
                detail = it.detail,
            )
        }
        val requestedBy = requesters.resolve(note) ?: return decline(noteId, NO_REQUESTER)
        val requestId = TSID.Factory.getTsid().toString()
        val captured = captureAs(requestedBy, noteId, requestId, MeetingAnalysisStage.SUMMARY_FIRST)
        if (!captured) return decline(noteId, "RECHECK_DECLINED", quiet = true)
        return requestId
    }

    fun requestEnrichment(noteId: String): String? {
        val note = notes.findById(noteId) ?: return null
        if (diarizations.jobStatus(noteId)?.outcome != DiarizationOutcome.SUCCEEDED) {
            return decline(noteId, "NOT_DIARIZED", quiet = true)
        }
        val primary = requests.findLatestPrimaryByNoteId(noteId)
        if (primary == null || primary.legacy) return decline(noteId, "NO_SUMMARY_FIRST_REQUEST", quiet = true)
        val requestedBy = requesters.resolve(note) ?: return decline(noteId, NO_REQUESTER)
        val requestId = TSID.Factory.getTsid().toString()
        val captured = captureAs(requestedBy, noteId, requestId, MeetingAnalysisStage.ITEM_ENRICHMENT)
        if (!captured) return decline(noteId, "ALREADY_REQUESTED", quiet = true)
        return requestId
    }

    fun retryRelations(noteId: String): String? {
        val note = notes.findById(noteId) ?: return null
        val requestedBy = requesters.resolve(note) ?: return decline(noteId, NO_REQUESTER)
        val requestId = TSID.Factory.getTsid().toString()
        val captured = captureAs(requestedBy, noteId, requestId, MeetingAnalysisStage.RELATIONS_RETRY)
        if (!captured) return decline(noteId, "RELATIONS_NOT_RETRYABLE")
        return requestId
    }

    private fun captureAs(
        requestedBy: String,
        noteId: String,
        requestId: String,
        stage: MeetingAnalysisStage,
    ): Boolean = try {
        capture.automatic(requestedBy, noteId, requestId, stage)
    } catch (error: WorkspaceNotFoundException) {
        metrics.requesterLeft()
        throw error
    }

    private fun decline(noteId: String, reason: String, quiet: Boolean = false, detail: Any? = null): String? {
        if (quiet) {
            log.debug("회의 분석 자동 요청 건너뜀: noteId={}, reason={}", noteId, reason)
        } else if (detail == null) {
            log.info("회의 분석 자동 요청 건너뜀: noteId={}, reason={}", noteId, reason)
        } else {
            log.info("회의 분석 자동 요청 건너뜀: noteId={}, reason={}, detail={}", noteId, reason, detail)
        }
        return null
    }

    fun requestNowRetryable(requestedBy: String, noteId: String): String {
        val requestId = TSID.Factory.getTsid().toString()
        capture.retryable(requestedBy, noteId, requestId)
        return requestId
    }

    private companion object {
        const val NO_REQUESTER = "NO_REQUESTER"
    }
}
