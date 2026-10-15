package com.heymoa.note.application

import com.heymoa.note.application.dto.SendNoteShareMailCommand
import com.heymoa.note.application.exception.NoteShareMailQuotaExceededException
import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.infra.persistence.NoteShareMailJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration

class SendNoteShareMailServiceIT(
    private val fixtures: Fixtures,
    private val sendNoteShareMail: SendNoteShareMailService,
    private val mails: NoteShareMailJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `같은 회의록에 동시에 보내도 받는 사람 누계는 한도를 넘지 않는다`() {
        val f = fixtures.memberWithNote()
        val recipients = List(NoteShareMail.MAX_RECIPIENTS) { "r$it@example.com" }
        val command = SendNoteShareMailCommand(f.userId, f.noteId, PDF, recipients, null, emptySet())
        val fits = NoteShareMail.MAX_RECIPIENTS_PER_NOTE / NoteShareMail.MAX_RECIPIENTS

        val results =
            runConcurrently(*Array(fits + 2) { { sendNoteShareMail(command) } }, timeout = Duration.ofSeconds(30))

        assertThat(results.filter { it.isSuccess }).hasSize(fits)
        assertThat(results.mapNotNull { it.exceptionOrNull() }).hasSize(2)
            .allMatch { it is NoteShareMailQuotaExceededException }
        assertThat(mails.count()).isEqualTo(fits.toLong())
    }

    private companion object {
        val PDF = "%PDF-1.7\n".toByteArray()
    }
}
