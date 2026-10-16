package com.heymoa.note.application

import com.heymoa.note.application.dto.SendNoteShareMailCommand
import com.heymoa.note.application.exception.NoteShareMailRateLimitedException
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
    fun `같은 사람이 동시에 보내도 시간당 상한을 넘지 않는다`() {
        val f = fixtures.memberWithNote()
        val command = SendNoteShareMailCommand(f.userId, f.noteId, PDF, listOf("a@example.com"), null, emptySet())
        val limit = NoteShareMail.MAX_SENDS_PER_WINDOW

        val results =
            runConcurrently(*Array(limit + 2) { { sendNoteShareMail(command) } }, timeout = Duration.ofSeconds(60))

        assertThat(results.filter { it.isSuccess }).hasSize(limit)
        assertThat(results.mapNotNull { it.exceptionOrNull() }).hasSize(2)
            .allMatch { it is NoteShareMailRateLimitedException }
        assertThat(mails.count()).isEqualTo(limit.toLong())
    }

    private companion object {
        val PDF = "%PDF-1.7\n".toByteArray()
    }
}
