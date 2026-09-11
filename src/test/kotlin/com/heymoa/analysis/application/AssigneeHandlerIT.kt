package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class AssigneeHandlerIT(
    private val assignees: AssigneeHandler,
    private val fixtures: Fixtures,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val participants: NoteParticipantRepository,
    private val labels: SpeakerAssignmentRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `회의 라벨은 한 참여자로 지정됐을 때만 사람으로 풀리고 아니면 라벨 그대로입니다`() {
        val f = fixtures.memberWithNote()
        val session = requireNotNull(sessions.save(TranscriptionSession.create(f.noteId, Instant.now())).id)
        listOf("S1", "S2").forEachIndexed { index, label ->
            segments.save(
                TranscriptSegment.create(session, f.noteId, index + 1L, "발언", index * 100L, index * 100L + 99).apply {
                    assignSpeaker(label)
                },
            )
        }
        val participant = participants.saveAll(listOf(NoteParticipant.member(f.noteId, f.userId))).single()
        labels.save(SpeakerAssignment.create(f.noteId, "S1", participant.id, f.userId))
        val assigned = Assignee.speaker(f.noteId, "S1")
        val unassigned = Assignee.speaker(f.noteId, "S2")

        val resolved = assignees.resolve(listOf(assigned, unassigned))

        assertThat(resolved[assigned]).isEqualTo(ResolvedAssignee.Person(AssigneeType.USER, f.userId, f.user.name))
        assertThat(resolved[unassigned]).isEqualTo(ResolvedAssignee.SpeakerLabel(f.noteId, "S2"))
    }
}
