package com.heymoa.agentcontext.application

import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock

class GetInternalTranscriptSegmentsServiceIT(
    private val service: GetInternalTranscriptSegmentsService,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val fixtures: Fixtures,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Test
    fun `after 이후를 sequence 오름차순으로 돌려준다`() {
        val fixture = recordingNote()
        (1L..3L).forEach { saveSegment(fixture, it) }

        val result = service(fixture.noteId, after = 1, limit = 100)

        assertThat(result.segments.map { it.sequence }).containsExactly(2, 3)
        assertThat(result.segments.first().text).isEqualTo("확정 발화 2")
    }

    @Test
    fun `limit 을 넘겨 요청해도 그 건수까지만 돌려준다`() {
        val fixture = recordingNote()
        (1L..5L).forEach { saveSegment(fixture, it) }

        val result = service(fixture.noteId, after = 0, limit = 2)

        assertThat(result.segments.map { it.sequence }).containsExactly(1, 2)
    }

    @Test
    fun `다른 노트의 확정 전사는 섞이지 않는다`() {
        val fixture = recordingNote()
        val other = recordingNote()
        saveSegment(fixture, 1)
        saveSegment(other, 1)

        val result = service(fixture.noteId, after = 0, limit = 100)

        assertThat(result.segments).hasSize(1)
        assertThat(result.segments.single().segmentId)
            .isNotEqualTo(segmentJpaRepository.findAll().first { it.noteId == other.noteId }.id)
    }

    @Test
    fun `진행 중 회의는 meetingEnded 가 false 이고 경계가 없다`() {
        val fixture = recordingNote()
        saveSegment(fixture, 1)

        val result = service(fixture.noteId, after = 0, limit = 100)

        assertThat(result.meetingEnded).isFalse()
        assertThat(result.boundarySequence).isNull()
    }

    @Test
    fun `종료한 회의는 경계가 마지막 sequence 다`() {
        val fixture = recordingNote()
        saveSegment(fixture, 1)
        saveSegment(fixture, 2)
        endMeeting(fixture)

        val result = service(fixture.noteId, after = 0, limit = 100)

        assertThat(result.meetingEnded).isTrue()
        assertThat(result.boundarySequence).isEqualTo(2)
    }

    @Test
    fun `확정 발화 없이 종료한 회의의 경계는 0 이다`() {
        val fixture = recordingNote()
        endMeeting(fixture)

        val result = service(fixture.noteId, after = 0, limit = 100)

        assertThat(result.segments).isEmpty()
        assertThat(result.meetingEnded).isTrue()
        assertThat(result.boundarySequence).isZero()
    }

    @Test
    fun `없는 노트는 거부한다`() {
        assertThatThrownBy { service("0000000000000", after = 0, limit = 100) }
            .isInstanceOf(NoteNotFoundException::class.java)
    }

    private fun recordingNote(): MemberWithNote {
        val fixture = fixtures.memberWithNote()
        mutateNote(fixture) { it.startMeetingBy(fixture.userId) }
        val session = TranscriptionSession.create(fixture.noteId, clock.instant().plusSeconds(60))
        session.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
        sessionJpaRepository.saveAndFlush(session)
        return fixture
    }

    private fun endMeeting(fixture: MemberWithNote) =
        mutateNote(fixture) { it.endMeetingBy(fixture.userId, clock.instant()) }

    private fun mutateNote(fixture: MemberWithNote, block: (Note) -> Unit) {
        val note = noteJpaRepository.findById(fixture.noteId).orElseThrow()
        block(note)
        noteJpaRepository.saveAndFlush(note)
    }

    private fun saveSegment(fixture: MemberWithNote, sequence: Long) {
        val session = sessionJpaRepository.findAll().first { it.noteId == fixture.noteId }
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(
                requireNotNull(session.id),
                fixture.noteId,
                sequence,
                "확정 발화 $sequence",
                startedAtMs = sequence * 1_000,
                endedAtMs = sequence * 1_000 + 500,
            ),
        )
    }
}
