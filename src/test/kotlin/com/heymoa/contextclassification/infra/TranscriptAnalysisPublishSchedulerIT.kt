package com.heymoa.contextclassification.infra

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.contextclassification.application.ApplyTranscriptAnalysisRunService
import com.heymoa.contextclassification.application.TranscriptAnalysisRunRepository
import com.heymoa.contextclassification.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.domain.operation.Citation
import com.heymoa.contextclassification.domain.operation.CreateOperation
import com.heymoa.contextclassification.domain.operation.ProposalDelta
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.ws.RecordingBrokerChannel
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * 테스트 프로파일의 tick 주기는 한 시간이라, 여기서 몇 초 안에 오는 메시지는 커밋 직후 kick 이
 * 보낸 것이다. 스위퍼를 직접 부르지 않는다.
 */
class TranscriptAnalysisPublishSchedulerIT(
    private val applyService: ApplyTranscriptAnalysisRunService,
    private val runRepository: TranscriptAnalysisRunRepository,
    private val recorded: RecordingBrokerChannel,
    private val objectMapper: ObjectMapper,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionJpaRepository,
    private val segmentRepository: TranscriptSegmentJpaRepository,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun clearRecorded() = recorded.reset()

    @Test
    fun `apply 가 커밋되면 tick 을 기다리지 않고 명제와 run 메시지가 브로커로 나간다`() {
        val (noteId, segmentId) = note()
        val runId = TestTsid.of("kick")

        applyService(
            ApplyTranscriptAnalysisRunCommand(
                noteId,
                runId,
                1,
                1,
                listOf(
                    ProposalDelta(
                        CreateOperation,
                        null,
                        ContextCandidateKind.DECISION,
                        "결정",
                        emptyList(),
                        listOf(Citation(segmentId, ContextEvidenceRole.SUPPORTS, "{}")),
                        "{}",
                        "{}",
                    ),
                ),
                emptyList(),
            ),
        )

        val destination = "/topic/notes/$noteId"
        assertThat(recorded.awaitAtLeast(destination, 2)).isTrue()
        assertThat(recorded.on(destination).map { objectMapper.readTree(it).path("type").asText() })
            .containsExactly("proposal.changed", "transcript-analysis-run.applied")
        assertThat(checkNotNull(runRepository.findById(runId)).publishedAt).isNotNull()
    }

    private fun note(): Pair<String, String> {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = sessionRepository.saveAndFlush(
            TranscriptionSession.create(noteId, Instant.now().plusSeconds(60)).also {
                it.activate(Instant.now(), 0, 16_000, 1)
            },
        )
        val segmentId = requireNotNull(
            segmentRepository.saveAndFlush(
                TranscriptSegment.create(requireNotNull(session.id), noteId, 1, "발화 1", 1000, 1900),
            ).id,
        )
        return noteId to segmentId
    }
}
