package com.heymoa.support.fixture

import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.infra.persistence.ToolApprovalEntity
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component
import java.util.Optional

/**
 * 테스트 준비·확인 코드가 도구 승인을 저장하고 읽는 자리다(APP-999). 승인 모델은 JPA 를 모른다. 포트는 등록을 `ON CONFLICT DO NOTHING`
 * 네이티브 INSERT(`insertIfAbsent`)로만 하고 그것은 대화가 있어야 들어가므로, 준비 코드는 엔티티로 곧바로 넣는다.
 *
 * **`saveAndFlush` 는 저장된 모델을 돌려준다.** `findByIdOrNull` 은 영속 엔티티를 모델로 옮겨 돌려준다.
 */
@Component
class ToolApprovalStore(private val approvalJpaRepository: ToolApprovalJpaRepository) {
    fun saveAndFlush(approval: ToolApproval): ToolApproval =
        approvalJpaRepository.saveAndFlush(ToolApprovalEntity.from(approval)).toDomain()

    fun findById(id: String): Optional<ToolApproval> = approvalJpaRepository.findById(id).map { it.toDomain() }

    fun findByIdOrNull(id: String): ToolApproval? = approvalJpaRepository.findByIdOrNull(id)?.toDomain()

    fun count(): Long = approvalJpaRepository.count()
}
