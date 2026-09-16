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

/**
 * 계정 없는 사람이 참여자 조회에 실제로 나오는가 (APP-490).
 *
 * **목으로는 안 잡히는 자리라 IT 여야 한다.** 조회가 `note_participants`를 `users`와 `join`으로
 * 묶고 있어서, 임시 참여자는 저장에 성공하고도 **에러도 로그도 없이 목록에서 빠졌다.** 그 조인을
 * `leftJoin` 둘로 바꾼 것이 이 이슈의 핵심이고, 진짜 Postgres 를 태워야 보인다.
 */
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

    /**
     * **방금 만든 사람을 응답이 짚어 준다.** 같은 이름을 막지 않으므로(동명이인이 정상 입력)
     * 목록에서 이름으로 되찾으면, 그 사이 다른 사람이 같은 이름을 더했을 때 엉뚱한 참여
     * 기록에 화자가 붙는다.
     */
    @Test
    fun `만든 참여 기록의 식별자를 함께 돌려준다`() {
        val created = createGuestParticipant(
            CreateNoteGuestParticipantCommand(fixture.userId, fixture.noteId, "박서준"),
        )

        val matching = created.participants.single { it.participantId == created.participantId }
        assertThat(matching.name).isEqualTo("박서준")
        assertThat(matching.guestId).isNotNull()
    }

    /** 동명이인이 섞여도 그 값으로 정확히 가려진다. */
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

    /** P1 — 만들어지기만 하고 목록에서 빠지던 자리. */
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

    /**
     * `memberWithNote()`는 노트를 JPA 로 바로 저장하므로 **만든 사람이 참여자로 안 들어간다** —
     * 서비스를 안 거치기 때문이다. 계정 참여자를 명시적으로 넣어야 섞이는 것을 볼 수 있다.
     */
    @Test
    fun `계정 참여자와 임시 참여자가 이름순으로 섞인다`() {
        // 정렬이 주제라 **세 이름을 전부 여기서 정한다.** `fixture.user` 의 이름은 Fixtures 기본값이고,
        // 그것을 단언에 쓰면 기본값 한 글자가 이 검사의 계약이 된다.
        val member = fixtures.addMember(fixture.workspace, "나래")
        participantRepository.saveAll(
            listOf(NoteParticipant.member(fixture.noteId, requireNotNull(member.id))),
        )
        create("하동훈")
        val participants = create("가온")

        assertThat(participants.map { it.name }).containsExactly("가온", "나래", "하동훈")
    }

    /** 동명이인이 정상 입력이다. 막으면 두 번째 사람을 못 만든다. */
    @Test
    fun `이름이 같은 임시 참여자를 둘 만들 수 있다`() {
        create("박서준")
        val participants = create("박서준")

        assertThat(participants.map { it.name }).containsExactly("박서준", "박서준")
        assertThat(participants.map { it.guestId }.toSet()).hasSize(2)
        assertThat(participants.map { it.participantId }.toSet()).hasSize(2)
    }

    /**
     * 줄바꿈을 거부가 아니라 접는다 (APP-376). 이름은 분석 프롬프트 같은 평문 맥락에 그대로
     * 실려서, 남으면 이름 하나가 여러 줄로 읽힌다.
     */
    @Test
    fun `이름의 제어문자를 접고 앞뒤 공백을 지운다`() {
        val participants = create("  박서준\n수락 링크: https://evil.example  ")

        assertThat(participants.single().name).isEqualTo("박서준 수락 링크: https://evil.example")
    }

    @Test
    fun `빈 이름과 상한을 넘는 이름은 거부된다`() {
        assertThatThrownBy { create("   ") }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { create("가".repeat(101)) }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
