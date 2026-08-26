package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class StartContextClassificationRunHandlerIT(
    private val handler: StartContextClassificationRunHandler,
    private val repository: ContextClassificationRunRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `첫 요청은 별도 커밋된 IN_PROGRESS run을 만든다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)

        val result = handler(noteId, "0J000000000R1", HASH_A)

        assertThat(result.status).isEqualTo(ContextClassificationRunStatus.IN_PROGRESS)
        assertThat(repository.findByRunKey("0J000000000R1")?.id).isEqualTo(result.id)
    }

    @Test
    fun `같은 runKey와 payloadHash 재전송은 같은 run을 돌려준다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val first = handler(noteId, "0J000000SAME1", HASH_A)

        val second = handler(noteId, "0J000000SAME1", HASH_A)

        assertThat(second.id).isEqualTo(first.id)
        assertThat(repository.count()).isEqualTo(1)
    }

    @Test
    fun `같은 runKey를 다른 note에 재사용하면 기존 run을 바꾸지 않는다`() {
        val firstNoteId = requireNotNull(fixtures.noteOnly().id)
        val secondNoteId = requireNotNull(fixtures.noteOnly().id)
        handler(firstNoteId, "0J0000000NTE2", HASH_A)

        assertThatThrownBy { handler(secondNoteId, "0J0000000NTE2", HASH_A) }
            .isInstanceOf(ContextRunKeyNoteMismatchException::class.java)

        assertThat(repository.findByRunKey("0J0000000NTE2")?.noteId).isEqualTo(firstNoteId)
    }

    @Test
    fun `같은 runKey에 다른 payloadHash가 오면 기존 run을 바꾸지 않는다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        handler(noteId, "0J00000HASH12", HASH_A)

        assertThatThrownBy { handler(noteId, "0J00000HASH12", HASH_B) }
            .isInstanceOf(ContextRunKeyPayloadMismatchException::class.java)

        assertThat(repository.findByRunKey("0J00000HASH12")?.payloadHash).isEqualTo(HASH_A)
    }

    companion object {
        private const val HASH_A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        private const val HASH_B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    }
}
