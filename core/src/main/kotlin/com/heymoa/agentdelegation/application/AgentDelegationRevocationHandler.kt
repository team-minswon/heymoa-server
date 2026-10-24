package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * **위임을 끊는 길은 이것 하나다(APP-1420).** 본인 회수·관리자 회수·외부 에이전트 끄기·떠날 때 회수(나가기·추방·탈퇴)·refresh 재사용
 * 회수가 모두 여기를 지난다.
 *
 * 위임 행에 회수를 적고, 그 자격과 OAuth 인가 기록(토큰)을 지운다 — 끊은 연결의 토큰을 남겨 둘 이유가 없다(처리방침 「연결을 끊으면
 * 삭제」). 위임 행과 사용 내역은 남는다 — 연결 화면의 끊긴 연결과 워크스페이스의 사용 기록이다. 이미 회수된 위임도 자격이 남아
 * 있으면 지운다(처음 사유는 그대로 둔다).
 *
 * 부르는 쪽이 위임 행을 잠가 읽고 자기 트랜잭션에서 부른다.
 */
@Component
class AgentDelegationRevocationHandler(
    private val delegations: AgentDelegationRepository,
    private val credentials: AgentCredentialRepository,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun revoke(locked: List<AgentDelegation>, reason: AgentDelegationRevokeReason, now: Instant) {
        if (locked.isEmpty()) return
        locked.forEach {
            it.revoke(reason, now)
            delegations.save(it)
        }
        credentials.deleteByDelegationIds(locked.map { requireNotNull(it.id) })
    }
}
