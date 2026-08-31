package com.heymoa.workspace.domain

import com.heymoa.common.domain.singleLine
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 계정 없이 회의에 참여한 사람. 워크스페이스가 소유하므로 같은 워크스페이스의 다음 회의에서
 * 다시 고를 수 있습니다.
 *
 * 이름이 전부입니다 — 이메일을 받지 않습니다. 연동은 사람이 고르는 것으로 정했으므로 자동
 * 매칭용 이메일이 풀 문제가 없고, 화자 드롭다운에서는 묻지도 않아 대부분 빈 채로 남습니다.
 * 대가는 임시 참여자끼리 동명이인을 가를 단서가 없다는 것입니다.
 */
@Entity
@Table(name = "workspace_guests")
class WorkspaceGuest private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val workspaceId: String,
    displayName: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = MAX_DISPLAY_NAME_LENGTH, nullable = false)
    var displayName: String = normalizeDisplayName(displayName)
        protected set

    init {
        require(workspaceId.length == 13) { "워크스페이스 ID는 13자리여야 합니다." }
    }

    fun rename(displayName: String) {
        this.displayName = normalizeDisplayName(displayName)
    }

    companion object {
        /**
         * [com.heymoa.workspace.domain.Workspace.MAX_NAME_LENGTH]와 같은 100이지만 그 상수를
         * 빌리지 않습니다. 같은 값인 것은 우연이 아니라 **같은 성격의 값**이기 때문이고(사람이
         * 치고 평문 맥락에 그대로 실림), 워크스페이스 이름 상한이 바뀔 때 여기가 따라 움직일
         * 이유는 없습니다.
         *
         * 계정 이름은 255지만 거기에 맞추지 않습니다 — 임시 참여자 이름은 화자 이름으로 분석
         * 프롬프트에 실리므로, 넓힐수록 이름이 아니라 문장이 들어갈 여지가 커집니다.
         */
        const val MAX_DISPLAY_NAME_LENGTH = 100

        fun create(workspaceId: String, displayName: String): WorkspaceGuest =
            WorkspaceGuest(workspaceId = workspaceId, displayName = displayName)

        /**
         * 거부가 아니라 접습니다 (APP-376). 붙여넣기로 딸려온 줄바꿈까지 막을 이유가 없고,
         * 줄바꿈이 남으면 이름 하나가 평문 맥락에서 여러 줄로 읽힙니다.
         */
        private fun normalizeDisplayName(value: String): String = singleLine(value).also {
            require(it.isNotEmpty() && it.length <= MAX_DISPLAY_NAME_LENGTH) {
                "임시 참여자 이름은 1~$MAX_DISPLAY_NAME_LENGTH 자여야 합니다."
            }
        }
    }
}
