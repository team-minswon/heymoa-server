package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

/**
 * `V34` 의 제목 백필은 **SQL 하나**라 코틀린 쪽에 붙들 자리가 없다. 그렇다고 안 보면 접는 규칙
 * 넷이 통째로 미검증으로 남는다 — 200자 · 앞뒤 공백 · 줄바꿈 접기 · 제어문자뿐인 질문.
 *
 * **마이그레이션을 다시 실행하지 않는다.** 그것은 이 저장소가 금지한 「일회성 마이그레이션을
 * 되돌리는 검사」다. 대신 **같은 식을 지금 데이터에 걸어** 규칙 자체를 붙든다 — 식이 바뀌면
 * 여기가 빨개진다.
 */
class AgentChatTitleBackfillIT(
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `줄바꿈과 탭이 공백 하나로 접히고 앞뒤 공백이 사라진다`() {
        assertThat(fold("  배포\n\n게이트를\t만들어줘  ")).isEqualTo("배포 게이트를 만들어줘")
    }

    /** **앞뒤로 두 번 떼는 것이 규칙이다** — 자르고 나면 200자 경계가 공백 위에 떨어질 수 있다. */
    @Test
    fun `200자로 자르고 경계에 남은 공백을 다시 뗀다`() {
        val long = "가".repeat(199) + "  꼬리"

        val folded = requireNotNull(fold(long))

        assertThat(folded).hasSize(199)
        assertThat(folded).doesNotEndWith(" ")
    }

    /** 접고 난 결과가 빈 문자열이면 **덮지 않는다** — 제목이 그대로 기본값이다. */
    @Test
    fun `제어문자뿐인 질문은 빈 문자열이 된다`() {
        assertThat(fold("\n\t\r ")).isEmpty()
    }

    /** 사람이 지은 제목은 조건이 걸러낸다 — 대상은 **전부 기본 제목인 행**이다. */
    @Test
    fun `사람이 지은 제목은 백필 대상이 아니다`() {
        val f = fixtures.memberWithNote()
        val chat = agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, "내가 지은 제목"))

        val targets = jdbcTemplate.queryForList(
            "SELECT id FROM agent_chats WHERE id = ? AND title = ?",
            String::class.java,
            chat.id,
            AgentChat.DEFAULT_TITLE,
        )

        assertThat(targets).isEmpty()
    }

    /** `V34` 와 **같은 식**이다. 마이그레이션이 바뀌면 이 문자열도 같이 바뀌어야 한다. */
    private fun fold(content: String): String? = jdbcTemplate.queryForObject(
        "SELECT btrim(left(btrim(regexp_replace(?, '[\\r\\n\\t\\f\\v]+', ' ', 'g')), 200))",
        String::class.java,
        content,
    )
}
