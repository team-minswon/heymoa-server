package com.heymoa.note.application

import com.heymoa.note.application.dto.UpdateNoteContextCommand
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class UpdateNoteContextServiceIT(
    private val update: UpdateNoteContextService,
    private val get: GetNoteService,
    private val notes: NoteRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `저장한 맥락이 노트 조회에 실리고 비우면 지워진다`() {
        val f = fixtures.memberWithNote()

        val saved = update(UpdateNoteContextCommand(f.userId, f.noteId, " 로드맵 ", " 첫 줄\n둘째 줄 "))
        assertThat(saved.contextTopic).isEqualTo("로드맵")
        assertThat(get(f.userId, f.noteId).contextBackground).isEqualTo("첫 줄\n둘째 줄")

        update(UpdateNoteContextCommand(f.userId, f.noteId, "", null))
        assertThat(get(f.userId, f.noteId).contextTopic).isNull()
        assertThat(get(f.userId, f.noteId).contextBackground).isNull()
    }

    @Test
    fun `종료된 회의는 거절하고 워크스페이스 밖 사람은 찾을 수 없다`() {
        val f = fixtures.memberWithNote()
        update(UpdateNoteContextCommand(f.userId, f.noteId, "주제", null))
        // 모델은 스냅샷이라 방금 바뀐 행을 다시 읽어 종료한다
        val note = requireNotNull(notes.findById(f.noteId)).apply {
            startMeetingBy(f.userId)
            endMeeting(Instant.now())
        }
        notes.save(note)

        assertThatThrownBy { update(UpdateNoteContextCommand(f.userId, f.noteId, "바꿈", null)) }
            .isInstanceOf(MeetingAlreadyEndedException::class.java)
        assertThat(get(f.userId, f.noteId).contextTopic).isEqualTo("주제")
        val outsider = fixtures.memberWithNote()
        assertThatThrownBy { update(UpdateNoteContextCommand(outsider.userId, f.noteId, "x", null)) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }
}
