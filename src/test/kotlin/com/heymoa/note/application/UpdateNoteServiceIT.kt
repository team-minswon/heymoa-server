package com.heymoa.note.application

import com.heymoa.note.application.dto.UpdateNoteCommand
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 사람의 노트 제목 수정이 **저장되는지** 봅니다. 모델은 변경 감지로 저장되지 않으므로 다시 읽어 확인합니다. */
class UpdateNoteServiceIT(
    private val updateNote: UpdateNoteService,
    private val notes: NoteRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `사람이 바꾼 제목이 저장된다`() {
        val f = fixtures.memberWithNote(title = "처음 제목")

        val result = updateNote(UpdateNoteCommand(f.userId, f.noteId, "바꾼 제목"))

        assertThat(result.title).isEqualTo("바꾼 제목")
        assertThat(notes.findById(f.noteId)?.title).isEqualTo("바꾼 제목")
    }
}
