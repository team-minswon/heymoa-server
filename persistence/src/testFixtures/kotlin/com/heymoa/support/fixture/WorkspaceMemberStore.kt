package com.heymoa.support.fixture

import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.springframework.stereotype.Component

/**
 * 테스트 준비·확인 코드가 워크스페이스 멤버를 저장하고 읽는 자리다(APP-997). 모델은 JPA 를 모르므로 Spring Data 저장소를 직접
 * 부르지 않고 포트([WorkspaceMemberRepository])를 거친다 — 포트에 없는 개수·전체 조회·전체 삭제·flush 만 영속 저장소를 쓴다.
 *
 * **`save`·`saveAndFlush` 는 저장된 모델을 돌려준다.** 넘긴 인스턴스에는 id 가 채워지지 않는다. 바꾼 모델은 `save` 해야 반영된다.
 */
@Component
class WorkspaceMemberStore(
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
) {
    fun save(member: WorkspaceMember): WorkspaceMember = workspaceMemberRepository.save(member)

    fun saveAndFlush(member: WorkspaceMember): WorkspaceMember =
        workspaceMemberRepository.save(member).also { workspaceMemberJpaRepository.flush() }

    fun saveAllAndFlush(members: Iterable<WorkspaceMember>): List<WorkspaceMember> =
        members.map { workspaceMemberRepository.save(it) }.also { workspaceMemberJpaRepository.flush() }

    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember? =
        workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long =
        workspaceMemberRepository.countByWorkspaceIdAndRole(workspaceId, role)

    fun findAll(): List<WorkspaceMember> = workspaceMemberJpaRepository.findAll().map { it.toDomain() }

    fun count(): Long = workspaceMemberJpaRepository.count()

    fun delete(member: WorkspaceMember) = workspaceMemberRepository.delete(member)

    fun deleteAll(members: Iterable<WorkspaceMember>) = members.forEach(::delete)

    fun deleteAll() = workspaceMemberJpaRepository.deleteAll()
}
