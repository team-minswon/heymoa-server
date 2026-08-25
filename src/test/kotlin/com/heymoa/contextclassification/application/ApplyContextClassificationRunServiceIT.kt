package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.TestTsid
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.security.MessageDigest

class ApplyContextClassificationRunServiceIT(
    private val applyService: ApplyContextClassificationRunService,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `없는 note로 apply하면 run을 만들기 전에 NOTE_NOT_FOUND로 끊는다`() {
        // 노트 확인이 insert 뒤에 있으면 FK 위반이 먼저 터져 계약이 약속한 404 대신 500 이 나간다.
        // DocsTest 는 applyService 를 목하므로 이 경로를 못 본다.
        assertThatThrownBy { applyService(command(MISSING_NOTE_ID)) }
            .isInstanceOf(NoteNotFoundException::class.java)

        assertThat(runCount()).isZero()
    }

    private fun runCount(): Long = requireNotNull(
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM context_classification_runs", Long::class.java),
    )

    private fun command(noteId: String) = ApplyContextClassificationCommand(
        noteId = noteId,
        runKey = TestTsid.of("missing-note-apply"),
        payloadHash = "a".repeat(64),
        snapshotKey = "b".repeat(64),
        fromSequence = 1,
        toSequence = 1,
        renderedLineMap = listOf(
            RenderedContextLine(1, ContextLineSource.BATCH, SEGMENT_ID, 1, 0, 3, sha("결정함")),
        ),
        deltas = listOf(
            CreateDelta(
                0,
                ContextCandidateKind.DECISION,
                "결정",
                listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, 1)),
                emptyList(),
            ),
        ),
        drops = emptyList(),
        partialInvalid = false,
    )

    private fun sha(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }

    companion object {
        private const val MISSING_NOTE_ID = "0J000MISSNG12"
        private const val SEGMENT_ID = "0HZX2K7M9Q4AC"
    }
}
