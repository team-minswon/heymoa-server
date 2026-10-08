package com.heymoa.config

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.shared.application.DbConstraint
import com.heymoa.shared.application.DbConstraint.Companion.violates
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowableOfType
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException

/**
 * `DbConstraint.violates` 가 **진짜 DB 위반**에서 제약 이름을 읽어내는지 본다. 공용 계층 단위 시험은 흉내 예외를 쓰므로
 * (`NamedConstraintViolation`) Hibernate 의 `getConstraintName()` 이 바뀌어도 모른다.
 */
class DbConstraintRealViolationIT(
    private val fixtures: Fixtures,
    private val turnRepository: AgentChatTurnRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `같은 워크스페이스와 제공자의 연결을 또 넣으면 그 제약 위반으로 알아본다`() {
        val workspace = fixtures.workspace()
        val user = fixtures.user()
        fixtures.toolConnection(workspace, user)

        val error = catchThrowableOfType(DataIntegrityViolationException::class.java) {
            fixtures.toolConnection(workspace, user)
        }

        assertThat(error).isNotNull()
        assertThat(error.violates(DbConstraint.TOOL_CONNECTION_WORKSPACE_PROVIDER)).isTrue()
        assertThat(error.violates(DbConstraint.AGENT_CHAT_TURN_LIVE)).isFalse()
    }

    @Test
    fun `한 대화에 진행 중인 턴을 또 넣으면 그 제약 위반으로 알아본다`() {
        val live = fixtures.liveTurn()

        val error = catchThrowableOfType(DataIntegrityViolationException::class.java) {
            turnRepository.save(AgentChatTurn.start(live.chatId))
        }

        assertThat(error).isNotNull()
        assertThat(error.violates(DbConstraint.AGENT_CHAT_TURN_LIVE)).isTrue()
        assertThat(error.violates(DbConstraint.TOOL_CONNECTION_WORKSPACE_PROVIDER)).isFalse()
    }
}
