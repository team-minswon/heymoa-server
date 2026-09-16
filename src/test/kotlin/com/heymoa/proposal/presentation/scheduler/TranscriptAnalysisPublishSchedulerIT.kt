package com.heymoa.proposal.presentation.scheduler

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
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
import java.time.Duration
import java.time.Instant

/**
 * 검사 프로파일에는 `@EnableScheduling` 이 없어 tick 이 아예 안 돈다. 여기서 오는 메시지는
 * 커밋 직후 kick 이 보낸 것뿐이다. 스위퍼를 직접 부르지 않는다.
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
                        ProposalKind.DECISION,
                        "결정",
                        emptyList(),
                        listOf(Citation(segmentId, CitationRole.SUPPORTS, "{}")),
                        "{}",
                        "{}",
                    ),
                ),
                emptyList(),
            ),
        )

        val destination = "/topic/notes/$noteId"
        // 기본 5 초는 CI 에서 모자란다. 여기서 볼 것은 tick(한 시간)을 안 기다렸나 하나뿐이다.
        assertThat(recorded.awaitAtLeast(destination, 2, Duration.ofSeconds(30))).isTrue()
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
