package com.heymoa.workspace.application.exception

import com.heymoa.shared.domain.BaseException

/**
 * 연동이 회의를 잠그는 사이 그 임시 참여자가 **다른 회의에 추가됐다.**
 *
 * 그 회의는 안 잠겨 있어 계획 밖이다. 여기서 더 잠그면 `임시 참여자 → 회의` 순서가 되어
 * 참여자 전체 교체(`회의 → 임시 참여자`)와 엇갈린다 — 데드락을 없애려고 만든 순서를 스스로
 * 어기는 셈이다. **물러나고 다시 부르게 한다.** 다음 호출은 그 회의까지 포함해 잠근다.
 *
 * 창이 좁고(읽기와 잠금 사이) 연동은 사람이 누르는 드문 작업이라, 재시도로 푸는 편이
 * 순서를 흐리는 것보다 싸다.
 */
class ConcurrentGuestLinkException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
