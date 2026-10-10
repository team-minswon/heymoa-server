package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteResultMailAudience
import com.heymoa.note.application.dto.SendNoteResultMailCommand
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * 결과 메일 접수가 수신자 행을 userId 마다 한 줄로 남기는가. 멤버 검사·명단 대조·하루 상한과 그 응답 코드는
 * `InternalNoteResultMailControllerApiTest` 가 봅니다.
 */
class SendNoteResultMailServiceIT(
    private val fixtures: Fixtures,
    private val sendNoteResultMail: SendNoteResultMailService,
    private val noteResultMailRepository: NoteResultMailRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `같은 멤버를 두 번 지정해도 수신자는 한 줄로 접수한다`() {
        val f = fixtures.memberWithNote()
        val member = requireNotNull(fixtures.addMember(f.workspace, "받는이").id)

        val result = sendNoteResultMail(command(f, NoteResultMailAudience.Users(listOf(member, member))))

        assertThat(result.recipientUserIds).containsExactly(member)
        assertThat(noteResultMailRepository.findRecipients(result.mailId)).hasSize(1)
    }

    private fun command(f: MemberWithNote, audience: NoteResultMailAudience) =
        SendNoteResultMailCommand(f.userId, f.noteId, audience, "회의 결과", "결정 사항을 공유합니다.")
}
