package com.heymoa.agentdelegation.application

import java.time.Instant

/** SAS 가 관리하는 등록 클라이언트 표(`oauth2_registered_client`)에 대한 우리 쪽 쓰기. 읽기·저장은 SAS 저장소가 한다. */
interface AgentOAuthClientRepository {
    /** [issuedBefore] 전에 등록했고 인가 기록이 하나도 없는 클라이언트를 지우고 지운 수를 돌려준다. */
    fun deleteUnusedIssuedBefore(issuedBefore: Instant): Int
}
