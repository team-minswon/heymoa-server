package com.heymoa.note.application

import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class CreateNoteGuestParticipantServiceIT(
    private val createGuestParticipant: CreateNoteGuestParticipantService,
    private val participantRepository: NoteParticipantRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var fixture: MemberWithNote

    @BeforeEach
    fun prepare() {
        fixture = fixtures.memberWithNote()
    }

    private fun create(displayName: String) =
        createGuestParticipant(CreateNoteGuestParticipantCommand(fixture.userId, fixture.noteId, displayName))
            .participants

    @Test
    fun `만든 참여 기록의 식별자를 함께 돌려준다`() {
        val created = createGuestParticipant(
            CreateNoteGuestParticipantCommand(fixture.userId, fixture.noteId, "박서준"),
        )

        val matching = created.participants.single { it.participantId == created.participantId }
        assertThat(matching.name).isEqualTo("박서준")
        assertThat(matching.guestId).isNotNull()
    }

    @Test
    fun `같은 이름이 이미 있어도 방금 만든 쪽을 가리킨다`() {
        val first = createGuestParticipant(
            CreateNoteGuestParticipantCommand(fixture.userId, fixture.noteId, "박서준"),
        )

        val second = createGuestParticipant(
            CreateNoteGuestParticipantCommand(fixture.userId, fixture.noteId, "박서준"),
        )

        assertThat(second.participantId).isNotEqualTo(first.participantId)
        assertThat(second.participants.map { it.participantId })
            .contains(first.participantId, second.participantId)
    }

    @Test
    fun `임시 참여자를 만들면 참여자 조회에 나온다`() {
        val participants = create("박서준")

        assertThat(participants).hasSize(1)
        with(participants.single()) {
            assertThat(name).isEqualTo("박서준")
            assertThat(guestId).isNotNull()
            assertThat(userId).isNull()
            assertThat(email).isNull()
            assertThat(participantId).isNotBlank()
        }
    }

    @Test
    fun `계정 참여자와 임시 참여자가 이름순으로 섞인다`() {
        val member = fixtures.addMember(fixture.workspace, "나래")
        participantRepository.saveAll(
            listOf(NoteParticipant.member(fixture.noteId, requireNotNull(member.id))),
        )
        create("하동훈")
        val participants = create("가온")

        assertThat(participants.map { it.name }).containsExactly("가온", "나래", "하동훈")
    }

    @Test
    fun `이름이 같은 임시 참여자를 둘 만들 수 있다`() {
        create("박서준")
        val participants = create("박서준")

        assertThat(participants.map { it.name }).containsExactly("박서준", "박서준")
        assertThat(participants.map { it.guestId }.toSet()).hasSize(2)
        assertThat(participants.map { it.participantId }.toSet()).hasSize(2)
    }
}
