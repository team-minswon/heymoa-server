package com.heymoa.shared.application.exception

import com.heymoa.shared.domain.BaseException

/** 녹음 중인 회의가 있어 탈퇴·워크스페이스 삭제를 받지 않는다(PRO-69). 녹음을 끝낸 뒤 다시 요청한다. */
class RecordingInProgressException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
