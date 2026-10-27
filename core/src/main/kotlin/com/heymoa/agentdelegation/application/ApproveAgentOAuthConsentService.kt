package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentAccessDisabledException
import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import com.heymoa.agentdelegation.application.exception.AgentOAuthWriteScopeNotRequestedException
import com.heymoa.agentdelegation.domain.AgentCredential
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.domain.AgentOAuthScopes
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceMemberChangeHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 외부 에이전트의 인가 요청을 허락한다(APP-886). 허락 한 번이 위임 하나다 — 같은 에이전트의 기존 위임에 묶지 않는다.
 *
 * **한 트랜잭션이다.** 위임, SAS 인가 코드, OAuth 자격 가운데 하나라도 실패하면 셋 다 남지 않는다(SAS JDBC 저장소가 이
 * 트랜잭션에 함께 든다 — `AgentOAuthStorageIT`). 워크스페이스 잠금과 멤버 확인은 개인 토큰 생성과 같다
 * ([CreateAgentDelegationService]) — 확인과 저장 사이에 내보내진 사람의 위임이 회수를 비켜 가지 못한다. 외부 에이전트가
 * 꺼진 워크스페이스면 거절하고, 트랜잭션이 되돌아가 인가 요청이 남는다 — 사용자는 다른 워크스페이스로 허락하거나 거절한다(APP-939).
 *
 * **진행 중 인가 기록을 먼저 잠그고 다시 읽는다.** 같은 요청의 거절([DenyAgentOAuthConsentService])이 같은 잠금을 잡으므로,
 * 늦게 온 쪽은 끝난 요청을 읽고 404 다. 잠그지 않으면 허락이 커밋한 뒤 거절이 기록을 지워, 위임만 남고 코드는 사라진다.
 *
 * **허락하는 범위는 사람이 정한다(APP-1461).** 읽기는 늘, 쓰기(`mcp:write`)는 할 일 변경을 허용했을 때만이다. 에이전트가 쓰기를
 * 요청했어도 허용하지 않으면 읽기만 허락한다. 요청하지 않은 쓰기를 허용하려 하면 입력 오류다.
 */
@Service
class ApproveAgentOAuthConsentService(
    private val authorizations: AgentOAuthAuthorizations,
    private val storageRepository: AgentOAuthStorageRepository,
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val delegationRepository: AgentDelegationRepository,
    private val credentialRepository: AgentCredentialRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** @return 에이전트로 돌아갈 주소(인가 코드와 에이전트의 state 를 실었다) */
    @Transactional
    operator fun invoke(userId: String, state: String, workspaceId: String, allowTaskChanges: Boolean = false): String {
        storageRepository.lockAuthorizationByState(state)
        val consent = authorizations.findPendingConsent(state, userId) ?: throw AgentOAuthRequestNotFoundException()
        if (allowTaskChanges &&
            AgentOAuthScopes.WRITE !in consent.scopes
        ) {
            throw AgentOAuthWriteScopeNotRequestedException()
        }
        val workspace = workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireMember(workspaceId, userId)
        if (!workspace.agentAccessAllowed) throw AgentAccessDisabledException()
        val delegation =
            delegationRepository.save(
                AgentDelegation.create(
                    userId,
                    workspaceId,
                    connectionName(consent),
                    clock.instant(),
                    AgentCredentialKind.OAUTH,
                    allowTaskChanges,
                ),
            )
        val delegationId = requireNotNull(delegation.id)
        val redirectUri = authorizations.approve(consent, userId, AgentOAuthScopes.granted(allowTaskChanges))
        credentialRepository.save(
            AgentCredential.oauth(delegationId, consent.registeredClientId, consent.authorizationId),
        )
        log.info(
            "외부 에이전트 OAuth 동의 허락 완료: userId={}, workspaceId={}, delegationId={}, clientId={}, allowTaskChanges={}",
            userId,
            workspaceId,
            delegationId,
            consent.clientId,
            allowTaskChanges,
        )
        return redirectUri
    }

    /**
     * 연결 이름은 에이전트가 등록한 이름을 50자에서 자른 것이다. SAS 는 이름 없이 오면 클라이언트 id 로 채우지만, NBSP 같은
     * 유니코드 공백만 담은 이름은 그대로 두어 다듬으면 빈다 — 그때는 일반 이름을 쓴다. 비면 위임이 만들어지지 않아 500 이 된다.
     */
    private fun connectionName(consent: PendingAgentOAuthConsent): String =
        consent.clientName.trim().take(AgentDelegation.MAX_NAME_LENGTH).trim().ifEmpty { FALLBACK_NAME }

    private companion object {
        const val FALLBACK_NAME = "외부 에이전트"
    }
}
