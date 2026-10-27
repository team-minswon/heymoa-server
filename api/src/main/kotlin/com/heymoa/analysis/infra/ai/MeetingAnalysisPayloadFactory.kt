package com.heymoa.analysis.infra.ai

import com.heymoa.analysis.application.MeetingAnalysisPayloadPort
import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.analysis.application.dto.MeetingAssigneeReference
import com.heymoa.analysis.application.dto.PriorNote
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.analysis.domain.MeetingAnalysisStage
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.domain.Agenda
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.time.ZoneId

@Component
class MeetingAnalysisPayloadFactory(private val mapper: ObjectMapper, private val properties: AnalysisProperties) :
    MeetingAnalysisPayloadPort {
    private val analysisZone = ZoneId.of("Asia/Seoul")

    /**
     * [stage] 의 영역을 요청하고 이전 실행을 재사용하지 않습니다. nullable 필드는 부재와 구분하려고 null 을 그대로 둡니다.
     * [requestedBy] 와 `workspaceId` 는 AI 가 서버 내부 지식 조회에 쓰는 권한 문맥이라 결과를 바꾸지 않아 `inputs` 밖에 둔다.
     *
     * 판 2 는 `schemaVersion` 을 싣고 늘 같은 값이던 `read` 칸 다섯을 뺍니다. 화자 없는 요청 A 는 화자 처리 전 상태로
     * 보냅니다. 화자 칸을 비우고 `speakerSourceSegmentIds` 도 null 로 둡니다(값이 있으면 heymoa-ai 가 모순으로 거절합니다).
     */
    override fun create(
        requestId: String,
        source: MeetingAnalysisSource,
        requestedBy: String,
        stage: MeetingAnalysisStage,
        priorNotes: List<PriorNote>,
    ): String {
        val facts = source.contents
        val ended = source.meetingStatus == MeetingStatus.ENDED
        val names = facts.participants.associate { it.participantId to it.name }
        val labels = facts.labelAssignments.associate { it.label to it.participantId }
        val speakers = linkedMapOf<String, String?>()
        val utterances = facts.utterances.map { utterance ->
            // 화자 id 는 지정과 무관하게 라벨이다. AI 담당이 라벨을 가리키면 서버가 조회 때 그 노트의 화자 지정으로 푼다
            val speaker = utterance.speakerLabel?.takeIf { stage.withSpeakers }
                ?.let { "${MeetingAssigneeReference.LABEL_PREFIX}$it" }
            if (speaker != null) speakers[speaker] = labels[utterance.speakerLabel]?.let { names[it] }
            mapOf(
                "id" to utterance.segmentId,
                "sequence" to utterance.sequence,
                "text" to utterance.text,
                "speakerId" to speaker,
                "startedAtMs" to utterance.startedAtMs,
            )
        }
        val proposals = facts.proposals.map { proposal ->
            mapOf(
                "reference" to mapOf("proposalId" to proposal.proposalId, "revision" to proposal.revision),
                "kind" to proposal.kind,
                "content" to proposal.content,
                "status" to proposal.status,
                "closeReason" to proposal.closeReason,
                "taskStatus" to source.taskStatuses[proposal.proposalId].takeIf {
                    proposal.kind == ProposalKind.ACTION_ITEM
                },
                "citations" to proposal.citations.map { mapOf("segmentId" to it.segmentId, "role" to it.role) },
                "resolves" to proposal.resolvesProposalId?.let { targetId ->
                    val target = facts.proposals.single { it.proposalId == targetId }
                    mapOf("proposalId" to targetId, "revision" to target.revision)
                },
            ).let {
                if (stage.schemaVersion == null || !properties.finalSummaryInputs) it - "taskStatus" else it
            }
        }
        val inputs = mapOf(
            "noteId" to source.noteId,
            "projectId" to source.projectId,
            "read" to read(source, ended, stage),
            "proposals" to proposals,
            "utterances" to utterances,
            "speakers" to speakers.map { (id, name) -> mapOf("id" to id, "name" to name) },
            "analysisDate" to source.meetingEndedAt?.atZone(analysisZone)?.toLocalDate()?.toString(),
            "approvalVersion" to source.approvalVersion,
            "participants" to facts.participants.mapNotNull { participant ->
                val owner = participant.userId?.let { AssigneeType.USER to it }
                    ?: participant.guestId?.let { AssigneeType.GUEST to it }
                owner?.let { (type, id) -> mapOf("type" to type, "id" to id, "name" to participant.name) }
            }.distinct(),
            "agendas" to facts.agendas.map { mapOf("agendaId" to it.agendaId, "content" to it.content) },
        ) + priorNotesOf(stage, priorNotes)
        return mapper.writeValueAsString(
            listOfNotNull(
                stage.schemaVersion?.let { "schemaVersion" to it },
                "requestId" to requestId,
                source.language?.let { "language" to it.code },
                "workspaceId" to source.workspaceId,
                "requestedBy" to requestedBy,
                "requestedRegions" to stage.regions,
                "callbackUrl" to "${properties.ai.callbackBaseUrl}/internal/v1/callbacks/meeting-analyses/$requestId",
                "inputs" to inputs,
            ).toMap(),
        )
    }

    /** 안건·명제 연결의 입력. 판 2 SUMMARY 와 RELATIONS 요청에 싣습니다. */
    private fun priorNotesOf(stage: MeetingAnalysisStage, notes: List<PriorNote>): Map<String, Any?> {
        // 앞선 노트가 없으면(설정으로 꺼졌거나 첫 회의) 키를 싣지 않습니다. 옛 heymoa-ai 는 모르는 칸을 거절합니다
        if (stage.schemaVersion == null || notes.isEmpty() ||
            stage.regions.none { it == MeetingAnalysisRegion.SUMMARY || it == MeetingAnalysisRegion.RELATIONS }
        ) {
            return emptyMap()
        }
        fun sentences(sentences: List<Agenda.Sentence>) =
            sentences.map { mapOf("text" to it.text, "proposalIds" to it.proposalIds) }
        return mapOf(
            "priorNotes" to notes.map { note ->
                mapOf(
                    "noteId" to note.noteId,
                    "startedAt" to note.startedAt.toString(),
                    "agendas" to note.agendas.map { agenda ->
                        mapOf(
                            "agendaId" to agenda.id,
                            "title" to agenda.title,
                            "completed" to agenda.completed,
                            "proposalIds" to agenda.proposalIds,
                            "description" to sentences(agenda.description),
                            "conclusions" to sentences(agenda.conclusions),
                            "openItems" to sentences(agenda.openItems),
                            "previous" to note.previousAgendas[agenda.id]?.let {
                                mapOf("noteId" to it.noteId, "agendaId" to it.agendaId)
                            },
                        ).let { if (properties.finalSummaryInputs) it else it - "previous" }
                    },
                    "proposals" to note.proposals.map { proposal ->
                        mapOf(
                            "reference" to mapOf("proposalId" to proposal.proposalId, "revision" to proposal.revision),
                            "kind" to proposal.kind,
                            "content" to proposal.content,
                            "status" to proposal.status,
                            "taskStatus" to proposal.taskStatus.takeIf { proposal.kind == ProposalKind.ACTION_ITEM },
                            "evidence" to proposal.evidence.map {
                                mapOf("sequence" to it.sequence, "speakerId" to it.speakerId, "text" to it.text)
                            },
                        ).let { if (properties.finalSummaryInputs) it else it - "taskStatus" }
                    },
                    "speakers" to note.speakers.map { mapOf("id" to it.id, "name" to it.name) },
                )
            },
        )
    }

    private fun read(source: MeetingAnalysisSource, ended: Boolean, stage: MeetingAnalysisStage): Map<String, Any?> {
        val facts = source.contents
        // heymoa-ai 는 화자 처리를 했다면 출처 줄 집합이 요청에 실린 전체 발화 ID 집합과 같아야 받습니다. 화자 분리가 성공했어도
        // 매핑 뒤 라벨이 바뀌었거나 매핑이 전사 일부만 덮으면 화자 처리 전으로 보내, 같은 이유로 계속 실패하지 않고 화자 없이
        // 분석하게 합니다
        val diarization = facts.diarization
        val sourceSegmentIds = diarization?.speakerSourceSegmentIds?.takeIf { ids ->
            stage.withSpeakers && diarization.outcome == DiarizationOutcome.SUCCEEDED &&
                ids.toSet() == facts.utterances.map { it.segmentId }.toSet()
        }
        val speakersProcessed = sourceSegmentIds != null
        val common = mapOf(
            "boundarySequence" to if (ended) facts.utterances.maxOfOrNull { it.sequence } ?: 0L else null,
            "meetingEnded" to ended,
            "speakersProcessed" to speakersProcessed,
            "speakerSourceSegmentIds" to sourceSegmentIds,
            "applyOrderKnown" to facts.applyOrderKnown,
            "applies" to facts.runs.map {
                mapOf(
                    "runId" to it.runId,
                    "fromSequence" to it.fromSequence,
                    "toSequence" to it.toSequence,
                    "status" to it.status,
                )
            },
        )
        if (stage.schemaVersion != null) return common
        return mapOf(
            "transcriptRevision" to null,
            "speakerRevision" to null,
            "speakerSourceRevision" to null,
            "complete" to true,
            "consistent" to true,
        ) + common
    }
}
