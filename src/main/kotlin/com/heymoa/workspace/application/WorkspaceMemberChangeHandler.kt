package com.heymoa.workspace.application

import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.exception.LastWorkspaceAdminException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 역할 변경·추방·나가기가 공유하는 불변식 — **워크스페이스에 ADMIN이 최소 한 명**.
 *
 * 이것은 행 사이의 조건이라 유니크 인덱스로 표현되지 않는다(부분 유니크로 표현되는 것은 "최대
 * 한 명"이고 필요한 것의 반대다). 락 없이 개수만 세면 ADMIN 둘이 서로를 동시에 강등할 때 두
 * 트랜잭션이 각각 "2명"을 읽고 통과해 **ADMIN이 0명**이 된다. 그러면 초대도 역할 변경도 추방도
 * 할 수 없는 워크스페이스가 남고 앱 안에서는 복구할 방법이 없다.
 */
@Component
class WorkspaceMemberChangeHandler(
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val userRepository: UserRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 멤버십 변경을 워크스페이스 단위로 직렬화한다.
     *
     * **호출자는 이것을 권한 검사보다 먼저 불러야 한다.** 검사와 변경 사이에 다른 트랜잭션이
     * 끼면 막으려던 레이스가 그대로 열린다.
     *
     * **트랜잭션 안에서만 부른다** — `Propagation.MANDATORY`로 강제한다. 트랜잭션 없이 부르면
     * Spring Data가 리포지토리 호출마다 자체 트랜잭션을 열어 `select ... for update`가 이 함수
     * 리턴 전에 커밋되고 락이 조용히 풀린다. 호출자가 트랜잭션을 안 열었으면 예외로 즉시 터뜨린다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lock(workspaceId: String) {
        workspaceRepository.findByIdForUpdate(workspaceId) ?: throw WorkspaceNotFoundException()
    }

    /**
     * [member]가 ADMIN 자리에서 빠져도 ADMIN이 남는가. 마지막 한 명이면 거부한다.
     *
     * **호출자는 [member]의 역할을 바꾸기 전에 불러야 한다.** 카운트가 [member] 자신을 포함하므로
     * 변경 후에 부르면(예: `member.changeRole(MEMBER)` 뒤) Hibernate auto-flush가 카운트 앞에 끼어
     * 이미 강등된 상태로 세어, ADMIN이 실제로는 2명이어도 마지막 한 명으로 오판해 거부한다.
     */
    fun requireAdminRemains(member: WorkspaceMember) {
        if (member.role != WorkspaceMemberRole.ADMIN) return
        val admins =
            workspaceMemberRepository.countByWorkspaceIdAndRole(member.workspaceId, WorkspaceMemberRole.ADMIN)
        if (admins <= 1) {
            throw LastWorkspaceAdminException()
        }
    }

    /**
     * 떠난 워크스페이스가 그 사용자의 기본이었으면 **가장 먼저 합류한 다른 워크스페이스**로 옮긴다.
     *
     * 남은 워크스페이스가 없으면 그대로 둔다 — 웹이 목록 첫 항목으로 폴백하고, 목록이 비면
     * "워크스페이스가 필요합니다" 화면을 그린다. 여기서 억지로 null을 만들지 않는 이유는
     * `defaultWorkspaceId`가 non-null 컬럼이기 때문이다.
     */
    fun repointDefaultWorkspace(userId: String, leftWorkspaceId: String) {
        val user = userRepository.findById(userId)
        if (user == null) {
            log.warn("멤버였던 사용자의 행을 찾을 수 없음: userId={}, leftWorkspaceId={}", userId, leftWorkspaceId)
            return
        }
        if (user.defaultWorkspaceId != leftWorkspaceId) return
        val next = workspaceMemberRepository.findOldestOtherMembership(userId, leftWorkspaceId) ?: return
        user.changeDefaultWorkspace(next.workspaceId)
        userRepository.save(user)
        log.info(
            "기본 워크스페이스 재지정: userId={}, leftWorkspaceId={}, nextWorkspaceId={}",
            userId,
            leftWorkspaceId,
            next.workspaceId,
        )
    }
}
