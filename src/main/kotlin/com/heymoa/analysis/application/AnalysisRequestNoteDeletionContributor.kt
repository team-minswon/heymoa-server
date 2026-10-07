package com.heymoa.analysis.application

import com.heymoa.note.application.NoteDeletionContributor
import org.springframework.stereotype.Component

@Component
class AnalysisRequestNoteDeletionContributor(private val analysisRequests: MeetingAnalysisRequestRepository) :
    NoteDeletionContributor {
    override fun analysisRequestIds(noteId: String): List<String> = analysisRequests.findIdsByNoteId(noteId)
}
