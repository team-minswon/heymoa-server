package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.ActiveAgentDelegation
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 외부 에이전트가 들고 온 토큰이 지금 살아 있는 위임을 가리키는지 판정한다. APP-803 의 MCP 인증이 요청마다 부른다.
 *
 * 거절은 전부 null 이다 — 없는 토큰·회수·만료·멤버 아님을 부르는 쪽이 가르면 응답이 그 차이를 흘린다.
 *
 * 멤버십을 여기서 **다시** 본다. 떠나면 리스너가 위임을 회수하지만, 위임은 새 권한을 만들지 않으므로 그 시점 권한을
 * 직접 확인하는 쪽이 정의에 맞고, 회수가 어떤 이유로 빠져도 여기서 막힌다.
 *
 * **위임 행을 잠그고 읽는다.** 잠그지 않으면, 이 판정이 위임을 읽은 뒤 회수가 커밋되고 그다음 사용 기록(`touch`)이
 * 커밋될 때 행 전체가 다시 쓰여 회수가 지워진다 — 회수한 토큰이 되살아난다. 잠그면 회수가 이 판정 뒤에 줄 서거나,
 * 먼저 끝난 회수를 이 판정이 본다.
 */
@Component
class ResolveAgentDelegationHandler(
    private val credentialRepository: AgentCredentialRepository,
    private val delegationRepository: AgentDelegationRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val tokenCodec: AgentTokenCodec,
) {
    /** 통과하면 그 요청을 「사용」으로 센다 — 만료가 뒤로 밀린다([com.heymoa.agentdelegation.domain.AgentDelegation.touch]). */
    @Transactional
    fun resolve(rawToken: String, now: Instant): ActiveAgentDelegation? {
        val credential = credentialRepository.findByTokenDigest(tokenCodec.digest(rawToken)) ?: return null
        val delegation = checkNotNull(delegationRepository.findByIdForUpdate(credential.delegationId))
        if (!delegation.isActive(now)) return null
        workspaceMemberRepository.findByWorkspaceIdAndUserId(delegation.workspaceId, delegation.userId) ?: return null
        delegation.touch(now)
        return ActiveAgentDelegation(requireNotNull(delegation.id), delegation.userId, delegation.workspaceId)
    }
}
