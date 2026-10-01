package com.heymoa.note.application

import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.note.application.dto.ReplaceNoteGuestParticipantsCommand
import com.heymoa.note.application.exception.NoteParticipantsConflictException
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.workspace.application.DeleteWorkspaceGuestService
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import com.heymoa.workspace.domain.WorkspaceGuest
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager

/**
 * 임시 참여자 교체의 **신뢰 경계와 차집합** (APP-490).
 *
 * **목으로는 아무것도 못 본다.** 거절의 근거가 서비스 코드가 아니라
 * `findAllByWorkspaceIdAndIdInForUpdate` 의 **워크스페이스 조건**이다 — 저장소를 목으로 두면
 * 「못 찾은 것으로 하자」고 검사가 스스로 답을 적는 꼴이라, 그 조건이 빠져도 초록이다.
 *
 * 남는 사람의 `NoteParticipant.id` 도 같은 이유로 진짜 Postgres 라야 뜻이 있다. 화자 연결이
 * `ON DELETE CASCADE` 로 그 id 를 물고 있어서, 전부 지우고 다시 넣는 구현으로 되돌아가면
 * 여기서만 빨개진다 ([ReplaceNoteParticipantsServiceIT] 가 계정 참여자 쪽에서 겪은 그 결함이다).
 */
class ReplaceNoteGuestParticipantsServiceIT(
    private val replaceGuests: ReplaceNoteGuestParticipantsService,
    private val createGuestParticipant: CreateNoteGuestParticipantService,
    private val participantHandler: NoteParticipantHandler,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
    private val fixtures: Fixtures,
    private val transactionManager: PlatformTransactionManager,
    private val deleteWorkspaceGuest: DeleteWorkspaceGuestService,
) : AbstractIntegrationTest() {
    private lateinit var fixture: MemberWithNote

    @BeforeEach
    fun prepare() {
        fixture = fixtures.memberWithNote()
    }

    private fun addGuest(displayName: String): String = requireNotNull(
        createGuestParticipant(CreateNoteGuestParticipantCommand(fixture.userId, fixture.noteId, displayName))
            .let { created -> created.participants.single { it.participantId == created.participantId }.guestId },
    )

    private fun replace(vararg guestIds: String) =
        replaceGuests(ReplaceNoteGuestParticipantsCommand(fixture.userId, fixture.noteId, guestIds.toList()))

    private fun guestsOnNote() = participantHandler.resolve(fixture.noteId)
        .filter { it.guestId != null }
        .associateBy({ requireNotNull(it.guestId) }, { it.participantId })

    /**
     * 식별자만 있으면 부를 수 있는 자리다. 남의 워크스페이스 임시 참여자를 **회의에 끌어들일 수
     * 있으면** 그 사람 이름이 이 회의의 전사문과 프롬프트에 실린다.
     */
    @Test
    fun `다른 워크스페이스의 임시 참여자는 넣을 수 없다`() {
        val mine = addGuest("우리 손님")
        val stranger = requireNotNull(
            workspaceGuestRepository.save(
                WorkspaceGuest.create(requireNotNull(fixtures.workspace("남의 팀").id), "남의 손님"),
            ).id,
        )

        assertThatThrownBy { replace(mine, stranger) }
            .isInstanceOf(WorkspaceGuestNotFoundException::class.java)

        // 통째로 거절한다 — 우리 쪽 한 명만 붙고 끝나면 요청한 것과 다른 상태가 남는다.
        assertThat(guestsOnNote()).containsOnlyKeys(mine)
    }

    /**
     * **차집합으로 저장한다.** 남는 사람의 참여 기록 id 가 바뀌면 그 회의의 화자 연결이
     * `ON DELETE CASCADE` 로 통째로 사라진다.
     */
    @Test
    fun `남는 사람의 참여 기록은 그대로 두고 빠질 사람만 뺀다`() {
        val stay = addGuest("남는이")
        val alsoStay = addGuest("같이 남는이")
        val leave = addGuest("빠질이")
        val before = guestsOnNote()

        replace(stay, alsoStay)

        val after = guestsOnNote()
        assertThat(after).containsOnlyKeys(stay, alsoStay)
        assertThat(after[stay]).isEqualTo(before[stay])
        assertThat(after[alsoStay]).isEqualTo(before[alsoStay])
        assertThat(before).containsKey(leave)
    }

    /** 회의에 아직 없는 임시 참여자를 더하는 쪽. 워크스페이스에만 있으면 붙는다. */
    @Test
    fun `회의에 없던 워크스페이스 임시 참여자를 넣는다`() {
        val existing = addGuest("이미 있는이")
        val newcomer = requireNotNull(
            workspaceGuestRepository.save(
                WorkspaceGuest.create(requireNotNull(fixture.workspace.id), "새로 오는이"),
            ).id,
        )

        val result = replace(existing, newcomer)

        assertThat(result.mapNotNull { it.guestId }).containsExactlyInAnyOrder(existing, newcomer)
        assertThat(guestsOnNote()).containsOnlyKeys(existing, newcomer)
    }

    /**
     * 잠글 것도 뺄 것도 없는 요청. **빈 집합으로 조회를 부르지 않는다** — `id IN ()` 는 SQL 이
     * 아니라서, 이 이른 반환이 없으면 아무것도 안 바꾸는 요청이 예외로 끝난다.
     */
    @Test
    fun `임시 참여자가 없는 회의에 빈 목록을 보내면 아무 일도 없다`() {
        assertThat(guestsOnNote()).isEmpty()

        assertThat(replace().mapNotNull { it.guestId }).isEmpty()
        assertThat(guestsOnNote()).isEmpty()
    }

    // ── 본 목록이 그 사이 바뀌었을 때 (APP-777) ────────────────────────────────────

    private fun replaceSeen(seen: List<String>, vararg guestIds: String) = replaceGuests(
        ReplaceNoteGuestParticipantsCommand(fixture.userId, fixture.noteId, guestIds.toList(), expectedGuestIds = seen),
    )

    @Test
    fun `본 임시 참여자 목록이 그 사이 바뀌었으면 저장하지 않고 충돌을 알린다`() {
        val kept = addGuest("남는 손님")
        val added = addGuest("남이 넣은 손님")

        // 나는 남이 넣기 전 화면(kept 하나)을 보고 전원 빼려 한다
        assertThatThrownBy { replaceSeen(listOf(kept)) }
            .isInstanceOf(NoteParticipantsConflictException::class.java)

        assertThat(guestsOnNote()).containsOnlyKeys(kept, added)
    }

    @Test
    fun `앞 요청이 잠금을 쥔 동안 줄 선 임시 참여자 교체는 앞 요청의 변경을 보고 충돌한다`() {
        val kept = addGuest("남는 손님")
        val other = addGuest("빠졌다 다시 들어올 손님")
        replace(kept)
        var laterFailure: Throwable? = null

        commitBehind(
            transactionManager,
            held = { replaceSeen(listOf(kept), kept, other) },
            blocked = { laterFailure = runCatching { replaceSeen(listOf(kept)) }.exceptionOrNull() },
        )

        assertThat(laterFailure).isInstanceOf(NoteParticipantsConflictException::class.java)
        assertThat(guestsOnNote()).containsOnlyKeys(kept, other)
    }

    @Test
    fun `본 임시 참여자 목록이 지금과 같으면 그대로 바꾼다`() {
        val kept = addGuest("남는 손님")
        val leaving = addGuest("빠질 손님")

        replaceSeen(listOf(leaving, kept), kept)

        assertThat(guestsOnNote()).containsOnlyKeys(kept)
    }

    /** 응답을 잃고 같은 본문을 다시 보낸 경우다. 결과가 지금과 같으면 덮을 것이 없다. */
    @Test
    fun `같은 교체를 다시 보내면 충돌하지 않는다`() {
        val kept = addGuest("남는 손님")
        val leaving = addGuest("빠질 손님")
        replaceSeen(listOf(kept, leaving), kept)

        replaceSeen(listOf(kept, leaving), kept)

        assertThat(guestsOnNote()).containsOnlyKeys(kept)
    }

    /**
     * 낡은 화면이 그 사이 **삭제된** 임시 참여자를 실어 보낸 경우다. 원인이 낡은 화면이므로 「다시 읽고 맞추기」로
     * 갈 수 있게 404 가 아니라 409 여야 한다.
     */
    @Test
    fun `그 사이 삭제된 임시 참여자를 실어 보내면 없음이 아니라 충돌로 알린다`() {
        val kept = addGuest("남는 손님")
        val gone = addGuest("지워질 손님")
        val admin = requireNotNull(fixtures.addMember(fixture.workspace, "관리자", WorkspaceMemberRole.ADMIN).id)
        deleteWorkspaceGuest(fixture.workspaceId, admin, gone)

        assertThatThrownBy { replaceSeen(listOf(kept, gone), kept, gone) }
            .isInstanceOf(NoteParticipantsConflictException::class.java)
    }
}
