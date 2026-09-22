package com.heymoa.workspace.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 관리자가 자기 행의 추방 버튼을 눌렀습니다. **화면이 잘못 그렸을 때 조용히 「나가기」로 성공하지
 * 않게** 거절합니다 — 엔드포인트를 둘로 나눈 이유가 권한 규칙이 다르기 때문입니다.
 *
 * 사용자 행동으로 날 수 있으므로 `require` 가 아니라 업무 예외입니다.
 */
class SelfRemovalNotAllowedException : BaseException("자기 자신은 추방할 수 없습니다. 나가기를 사용하세요.")
