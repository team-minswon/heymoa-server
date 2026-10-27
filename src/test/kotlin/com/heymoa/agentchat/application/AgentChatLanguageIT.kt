package com.heymoa.agentchat.application

import com.heymoa.shared.domain.Language
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.user.application.ChangeUserLanguageService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class AgentChatLanguageIT(
    private val creation: AgentChatTurnCreationHandler,
    private val chats: AgentChatRepository,
    private val changeLanguage: ChangeUserLanguageService,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `첫 메시지의 언어를 고정하고 설정 변경은 새 대화부터 적용합니다`() {
        val f = fixtures.memberWithNote()
        changeLanguage(f.userId, Language.KO)
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        assertThat(chats.findById(chatId)?.language).isNull()
        changeLanguage(f.userId, Language.EN)
        val first = creation.create(f.userId, chatId, "질문", emptyList())
        assertThat(chats.findById(chatId)?.language).isEqualTo(Language.EN)

        creation.discard(first)
        changeLanguage(f.userId, Language.KO)
        creation.create(f.userId, chatId, "다음 질문", emptyList())
        assertThat(chats.findById(chatId)?.language).isEqualTo(Language.EN)

        val nextChat = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        creation.create(f.userId, nextChat, "새 대화", emptyList())
        assertThat(chats.findById(nextChat)?.language).isEqualTo(Language.KO)
    }

    @Test
    fun `미설정 사용자의 첫 메시지는 한국어로 확정됩니다`() {
        val f = fixtures.memberWithNote()
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        val first = creation.create(f.userId, chatId, "질문", emptyList())
        assertThat(chats.findById(chatId)?.language).isEqualTo(Language.KO)
        creation.discard(first)
        changeLanguage(f.userId, Language.EN)
        creation.create(f.userId, chatId, "다음 질문", emptyList())
        assertThat(chats.findById(chatId)?.language).isEqualTo(Language.KO)
    }

    @Test
    fun `기존 대화는 영어 사용자의 다음 메시지에도 한국어를 유지합니다`() {
        val f = fixtures.memberWithNote()
        val chatId = TestTsid.of("legacy-language")
        // 언어를 모르던 앱이 만든 행처럼 새 열을 명시하지 않습니다.
        jdbc.update(
            """
            insert into agent_chats (id, user_id, workspace_id, title, title_source, created_at, updated_at)
            values (?, ?, ?, '기존 대화', 'DEFAULT', now(), now())
            """.trimIndent(),
            chatId,
            f.userId,
            f.workspaceId,
        )
        changeLanguage(f.userId, Language.EN)
        creation.create(f.userId, chatId, "질문", emptyList())
        assertThat(chats.findById(chatId)?.language).isEqualTo(Language.KO)
    }
}
