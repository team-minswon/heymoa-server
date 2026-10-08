package com.heymoa.analysis.application.exception

import com.heymoa.shared.domain.BaseException

class MeetingReviewConflictException : BaseException("검토본이 변경되었습니다. 다시 읽은 뒤 저장해 주세요.")
