package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.MeetingAnalysisWriteHandler
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRequestKind
import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.dto.NoteDeletionReconnectionResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class ReceiveNoteDeletionReconnectionService(
    private val requests: MeetingAnalysisRequestRepository,
    private val analysisWriter: MeetingAnalysisWriteHandler,
    private val notes: NoteRepository,
    private val inputs: NoteDeletionReconnectionInputsHandler,
    private val codec: NoteDeletionReconnectionCodec,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(requestId: String, result: NoteDeletionReconnectionResult) {
        if (!analysisWriter.lockRequestSource(requestId)) throw MeetingAnalysisRequestNotFoundException()
        val request = requests.findByIdForUpdate(requestId) ?: throw MeetingAnalysisRequestNotFoundException()
        if (request.kind != MeetingAnalysisRequestKind.NOTE_DELETION_RECONNECTION) {
            throw MeetingAnalysisRequestNotFoundException()
        }
        if (request.inputInvalidated) conflict()
        val previous = request.callbackBody
        if (previous != null) {
            if (codec.readResult(previous) != result) {
                throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.CALLBACK_BODY_DIFFERENT)
            }
            return
        }
        val input = codec.readInput(request.requestBody)
        input.meetings.map { it.noteId }.sorted().forEach {
            if (notes.findByIdForUpdate(it) == null) conflict()
        }
        if (inputs.build(requestId, input.projectId, input.groups)?.inputVersion != input.inputVersion ||
            result.inputVersion != input.inputVersion
        ) {
            conflict()
        }
        NoteDeletionReconnectionValidation.validate(input, result)
        request.storeCallback(codec.writeResult(result), clock.instant())
        analysisWriter.saveRequest(request)
    }

    private fun conflict(): Nothing =
        throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.INPUT_INVALIDATED)
}
