package com.heymoa.note.presentation.ws

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionSource
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.presentation.api.dto.ContextCandidateEvidenceResponse
import com.heymoa.contextclassification.presentation.api.dto.ContextCandidateRevisionResponse
import com.heymoa.contextclassification.presentation.api.dto.ContextClassificationAppliedRangeResponse
import com.heymoa.contextclassification.presentation.api.dto.ContextClassificationApplyStatus
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.asyncapi.AsyncApiContract
import org.junit.jupiter.api.Test

class NoteTopicWebSocketDocsTest {
    private val objectMapper = jacksonObjectMapper()
    private val contract = AsyncApiContract.load()

    @Test
    fun `실제 노트 토픽 DTO 직렬화가 AsyncAPI message schema와 일치한다`() {
        noteTopicMessages().forEach { (name, message) ->
            contract.assertJsonMessage(name, objectMapper.writeValueAsString(message))
        }
    }

    @Test
    fun `노트 토픽의 모든 JSON example이 자기 schema와 일치한다`() {
        noteTopicMessages().forEach { (name) ->
            contract.assertJsonMessage(name, objectMapper.writeValueAsString(contract.messageExample(name)))
        }
    }

    @Test
    fun `노트 토픽 destination이 실제 발행 경로와 일치한다`() {
        contract.assertChannelAddress("noteTopic", "/topic/notes/{noteId}")
    }

    private fun noteTopicMessages(): List<Pair<String, NoteTopicMessage>> = listOf(
        "NoteTranscriptPartialEvent" to NoteTopicMessage.TranscriptPartial(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
            utteranceId = DocsFixtures.SEGMENT_ID,
            confirmedText = "오늘 회의에서는",
            pendingText = " 온보딩",
        ),
        "NoteTranscriptFinalEvent" to NoteTopicMessage.TranscriptFinal(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
            segmentId = DocsFixtures.SEGMENT_ID,
            utteranceId = DocsFixtures.NOTE_ID,
            sequence = 1,
            text = "오늘 회의에서는 출시 일정을 논의했습니다.",
            startedAtMs = 0,
            endedAtMs = 8_230,
        ),
        "NoteMeetingStartedEvent" to NoteTopicMessage.MeetingStarted(),
        "NoteMeetingEndedEvent" to NoteTopicMessage.MeetingEnded(),
        "NoteRecordingStartedEvent" to NoteTopicMessage.RecordingStarted(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
        ),
        "NoteRecordingStoppedEvent" to NoteTopicMessage.RecordingStopped(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
        ),
        "NoteChatTokenEvent" to NoteTopicMessage.ChatToken(delta = "안녕하세요"),
        "NoteChatMessageEndEvent" to NoteTopicMessage.ChatMessageEnd(
            messageId = DocsFixtures.SEGMENT_ID,
            content = "안녕하세요",
        ),
        "NoteChatLockEvent" to NoteTopicMessage.ChatLock(
            chatId = DocsFixtures.NOTE_ID,
            locked = false,
            lockedByUserId = null,
        ),
        "ContextCandidateChanged" to NoteTopicMessage.ContextCandidateChanged(
            eventId = DocsFixtures.ANALYSIS_ID,
            changeOrdinal = 1,
            occurredAt = "2026-08-25T01:02:03.456Z",
            candidate = ContextCandidateRevisionResponse(
                candidateId = DocsFixtures.NOTE_ID,
                revision = 1,
                operation = ContextCandidateOperation.RESOLVE,
                revisionSource = ContextCandidateRevisionSource.LIVE,
                kind = ContextCandidateKind.DECISION,
                status = ContextCandidateStatus.OPEN,
                closeReason = null,
                content = "출시일을 확정했습니다.",
                createdSequence = 8,
                lastEvidenceSequence = 8,
                aiSemanticRevisionCount = 0,
                resolvesCandidateId = DocsFixtures.PROJECT_ID,
                evidence = listOf(
                    ContextCandidateEvidenceResponse(
                        segmentId = DocsFixtures.SEGMENT_ID,
                        sequence = 8,
                        startedAtMs = 5_000,
                        endedAtMs = 8_000,
                        text = "출시일은 9월 1일입니다.",
                        role = ContextEvidenceRole.SUPPORTS,
                    ),
                ),
            ),
        ),
        "ContextClassificationBatchApplied" to NoteTopicMessage.ContextClassificationBatchApplied(
            eventId = DocsFixtures.MEETING_ITEM_ID,
            occurredAt = "2026-08-25T01:02:03.456Z",
            range = ContextClassificationAppliedRangeResponse(
                runKey = "0J0000000RN42",
                applyStatus = ContextClassificationApplyStatus.PARTIAL_RECORDED,
                fromSequence = 25,
                toSequence = 32,
                fromStartedAtMs = 10_000,
                toEndedAtMs = 20_000,
                rawDeltaSaturated = true,
                semanticUnitSaturated = false,
                appliedAt = "2026-08-25T01:02:03.456Z",
            ),
        ),
    )
}
