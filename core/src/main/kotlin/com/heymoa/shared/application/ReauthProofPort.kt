package com.heymoa.shared.application

import com.heymoa.shared.domain.ReauthPurpose

/**
 * 최근 Google 재로그인 증명(PRO-69, APP-1378). 짧게 살고, 발급받은 사용자·작업에 묶이고, 한 번만 쓴다. 증명 원문은 HttpOnly
 * 쿠키로만 오가고 저장소에는 그 해시만 남는다.
 */
interface ReauthProofPort {
    fun issue(userId: String, purpose: ReauthPurpose): String

    /** [proof] 가 [userId]·[purpose] 의 살아 있는 증명인가. 쓰지 않는다 — 요청이 거절돼도 다시 쓸 수 있게. */
    fun isValid(proof: String?, userId: String, purpose: ReauthPurpose): Boolean

    /** 작업이 커밋된 뒤 부른다. 같은 증명을 다시 쓰지 못한다. */
    fun consume(proof: String)
}
