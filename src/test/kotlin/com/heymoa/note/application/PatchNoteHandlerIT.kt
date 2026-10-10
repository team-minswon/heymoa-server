package com.heymoa.note.application

import com.heymoa.note.application.dto.PatchNoteCommand
import com.heymoa.shared.application.FieldPatch
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * 에이전트의 노트 제목 수정이 **저장되는지**와 무엇을 덮었다고 알리는지 봅니다. 모델은 변경 감지로 저장되지 않으므로 결과마다
 * 다시 읽어 확인합니다.
 */
class PatchNoteHandlerIT(
    private val patchNote: PatchNoteHandler,
    private val notes: NoteRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `카드에 보인 제목이 지금 제목이면 덮은 것이 아니고 다르면 title 을 알린다 둘 다 저장된다`() {
        val f = fixtures.memberWithNote(title = "처음 제목")

        val same = patchNote(PatchNoteCommand(f.userId, f.noteId, FieldPatch("title", "에이전트 제목", "처음 제목")))
        assertThat(same.overwritten).isEmpty()
        assertThat(notes.findById(f.noteId)?.title).isEqualTo("에이전트 제목")

        val stale = patchNote(PatchNoteCommand(f.userId, f.noteId, FieldPatch("title", "다시 바꾼 제목", "처음 제목")))
        assertThat(stale.overwritten).containsExactly("title")
        assertThat(stale.result.title).isEqualTo("다시 바꾼 제목")
        assertThat(notes.findById(f.noteId)?.title).isEqualTo("다시 바꾼 제목")
    }
}
