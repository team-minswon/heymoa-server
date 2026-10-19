package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentTranscriptPage
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentTranscriptPageService(
    private val transcripts: InternalTranscriptSyncQueryDao,
    private val properties: AgentQueryProperties,
    private val speakers: AgentSpeakerHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(noteId: String, after: Long, throughSequence: Long?, limit: Int?): AgentTranscriptPage {
        val size = limit ?: properties.transcriptPageSize
        if (after < 0 || size !in 1..properties.transcriptPageSize ||
            (throughSequence != null && (throughSequence < 0 || after > throughSequence)) ||
            (after > 0 && throughSequence == null)
        ) {
            throw AgentQueryInvalidException()
        }
        val update = transcripts.findUpdate(noteId) ?: throw NoteNotFoundException()
        val through = throughSequence ?: update.maxSequence
        if (through > update.maxSequence) throw AgentQueryInvalidException()
        val rows = transcripts.findSegmentsAfter(noteId, after, size + 1, through)
        val hasMore = rows.size > size
        val selected = rows.take(size)
        return AgentTranscriptPage(
            selected,
            through,
            selected.lastOrNull()?.sequence?.takeIf {
                hasMore
            },
            hasMore,
            update.meetingEnded,
            speakers.read(noteId, selected),
        )
    }
}
