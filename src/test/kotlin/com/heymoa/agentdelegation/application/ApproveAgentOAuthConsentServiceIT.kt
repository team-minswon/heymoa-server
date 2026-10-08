package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentAccessDisabledException
import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.AgentDelegationStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.oauth.AgentOAuthTestClient
import com.heymoa.support.oauth.AgentOAuthTestClient.Companion.AGENT_STATE
import com.heymoa.support.oauth.AgentOAuthTestClient.Companion.CALLBACK
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager

/** 인가 기록은 실제 인가 요청(HTTP)으로 만든다 — SAS 가 저장한 진행 중 기록을 그대로 이어 받는지 본다. */
class ApproveAgentOAuthConsentServiceIT(
    private val approveAgentOAuthConsentService: ApproveAgentOAuthConsentService,
    private val denyAgentOAuthConsentService: DenyAgentOAuthConsentService,
    private val transactionManager: PlatformTransactionManager,
    private val oauth: AgentOAuthTestClient,
    private val fixtures: Fixtures,
    private val delegationStore: AgentDelegationStore,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `허락하면 위임 하나와 그 OAuth 자격과 인가 코드가 실린 돌아갈 주소가 생긴다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val client = oauth.client(name = "Claude Code (heymoa)")
        val state = oauth.pendingConsent(client.clientId, userId)

        val redirectUri = approveAgentOAuthConsentService(userId, state, requireNotNull(workspace.id))

        assertThat(redirectUri).startsWith("$CALLBACK?")
        assertThat(oauth.queryParam(redirectUri, "state")).isEqualTo(AGENT_STATE)
        val code = requireNotNull(oauth.queryParam(redirectUri, "code"))
        val delegation = delegationStore.findAllDelegations().single { it.userId == userId }
        assertThat(delegation.workspaceId).isEqualTo(workspace.id)
        assertThat(delegation.name).isEqualTo("Claude Code (heymoa)")
        val credential = delegationStore.findAllCredentials().single { it.delegationId == delegation.id }
        assertThat(credential.kind).isEqualTo(AgentCredentialKind.OAUTH)
        assertThat(credential.oauthRegisteredClientId).isEqualTo(client.id)
        val storedCode = jdbcTemplate.queryForObject(
            "select authorization_code_value from oauth2_authorization where id = ?",
            String::class.java,
            credential.oauthAuthorizationId,
        )
        assertThat(storedCode).startsWith("sha256:").doesNotContain(code)
    }

    @Test
    fun `같은 에이전트가 다시 인가를 요청해도 동의를 건너뛰지 않는다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val client = oauth.client()
        approveAgentOAuthConsentService(userId, oauth.pendingConsent(client.clientId, userId), workspace.id!!)

        // 다시 동의 화면으로 가지 않으면 pendingConsent 가 실패한다
        val second = oauth.pendingConsent(client.clientId, userId)
        approveAgentOAuthConsentService(userId, second, workspace.id!!)

        assertThat(delegationStore.findAllDelegations().count { it.userId == userId }).isEqualTo(2)
    }

    @Test
    fun `이미 허락한 요청이나 다른 사람의 요청은 찾을 수 없고 위임이 생기지 않는다`() {
        val workspace = fixtures.workspace()
        val me = requireNotNull(fixtures.addMember(workspace).id)
        val other = requireNotNull(fixtures.addMember(workspace, name = "다른 사람").id)
        val client = oauth.client()
        val approved = oauth.pendingConsent(client.clientId, me)
        approveAgentOAuthConsentService(me, approved, workspace.id!!)
        val othersState = oauth.pendingConsent(client.clientId, other)

        assertThatThrownBy { approveAgentOAuthConsentService(me, approved, workspace.id!!) }
            .isInstanceOf(AgentOAuthRequestNotFoundException::class.java)
        assertThatThrownBy { approveAgentOAuthConsentService(me, othersState, workspace.id!!) }
            .isInstanceOf(AgentOAuthRequestNotFoundException::class.java)
        assertThatThrownBy { approveAgentOAuthConsentService(me, "no-such-state", workspace.id!!) }
            .isInstanceOf(AgentOAuthRequestNotFoundException::class.java)
        assertThat(delegationStore.findAllDelegations().count { it.userId == me }).isEqualTo(1)
    }

    @Test
    fun `멤버가 아닌 워크스페이스로 허락하면 거절되고 위임도 인가 코드도 남지 않는다`() {
        val mine = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(mine).id)
        val notMine = fixtures.workspace(name = "남의 팀")
        val client = oauth.client()
        val state = oauth.pendingConsent(client.clientId, userId)

        assertThatThrownBy { approveAgentOAuthConsentService(userId, state, requireNotNull(notMine.id)) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)

        assertThat(delegationStore.findAllDelegations().count { it.userId == userId }).isZero()
        val codes = jdbcTemplate.queryForObject(
            "select count(*) from oauth2_authorization where registered_client_id = ? and authorization_code_value is not null",
            Int::class.java,
            client.id,
        )
        assertThat(codes).isZero()
        // 진행 중 요청은 그대로라 맞는 워크스페이스로 다시 허락할 수 있다
        approveAgentOAuthConsentService(userId, state, requireNotNull(mine.id))
    }

    @Test
    fun `외부 에이전트가 꺼진 워크스페이스로 허락하면 거절되고 같은 요청을 다른 워크스페이스로 허락할 수 있다`() {
        val disabled = fixtures.workspace(name = "막힌 팀", agentAccessAllowed = false)
        val user = fixtures.addMember(disabled)
        val userId = requireNotNull(user.id)
        val allowed = fixtures.workspace(name = "열린 팀")
        fixtures.member(allowed, user)
        val client = oauth.client()
        val state = oauth.pendingConsent(client.clientId, userId)

        assertThatThrownBy { approveAgentOAuthConsentService(userId, state, requireNotNull(disabled.id)) }
            .isInstanceOf(AgentAccessDisabledException::class.java)

        assertThat(delegationStore.findAllDelegations().count { it.userId == userId }).isZero()
        val codes = jdbcTemplate.queryForObject(
            "select count(*) from oauth2_authorization where registered_client_id = ? and authorization_code_value is not null",
            Int::class.java,
            client.id,
        )
        assertThat(codes).isZero()
        approveAgentOAuthConsentService(userId, state, requireNotNull(allowed.id))
        assertThat(
            delegationStore.findAllDelegations().single {
                it.userId == userId
            }.workspaceId,
        ).isEqualTo(allowed.id)
    }

    /** 허락이 기록을 잠근 채 커밋하기 전에 거절을 들이민다. 거절은 끝난 요청을 읽어야 하고, 허락한 코드는 남아야 한다. */
    @Test
    fun `같은 요청을 허락하는 동안 거절하면 거절은 찾을 수 없고 허락한 연결과 코드가 남는다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val state = oauth.pendingConsent(oauth.client().clientId, userId)
        var denied: Result<String>? = null

        commitBehind(
            transactionManager,
            held = { approveAgentOAuthConsentService(userId, state, requireNotNull(workspace.id)) },
            blocked = { denied = runCatching { denyAgentOAuthConsentService(userId, state) } },
        )

        assertThat(denied?.exceptionOrNull()).isInstanceOf(AgentOAuthRequestNotFoundException::class.java)
        val delegation = delegationStore.findAllDelegations().single { it.userId == userId }
        val credential = delegationStore.findAllCredentials().single { it.delegationId == delegation.id }
        val codes = jdbcTemplate.queryForObject(
            "select count(*) from oauth2_authorization where id = ? and authorization_code_value is not null",
            Int::class.java,
            credential.oauthAuthorizationId,
        )
        assertThat(codes).isEqualTo(1)
    }

    @Test
    fun `등록 이름이 유니코드 공백뿐이면 일반 이름을 쓴다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val client = oauth.client(name = "\u00A0\u00A0")

        approveAgentOAuthConsentService(userId, oauth.pendingConsent(client.clientId, userId), workspace.id!!)

        assertThat(delegationStore.findAllDelegations().single { it.userId == userId }.name).isEqualTo("외부 에이전트")
    }

    @Test
    fun `등록 이름이 50자를 넘으면 잘라서 연결 이름으로 쓴다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val client = oauth.client(name = "가".repeat(60))

        approveAgentOAuthConsentService(userId, oauth.pendingConsent(client.clientId, userId), workspace.id!!)

        assertThat(delegationStore.findAllDelegations().single { it.userId == userId }.name).isEqualTo("가".repeat(50))
    }
}
