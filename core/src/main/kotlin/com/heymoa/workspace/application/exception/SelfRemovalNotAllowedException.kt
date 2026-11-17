package com.heymoa.workspace.application.exception

import com.heymoa.shared.domain.BaseException

class SelfRemovalNotAllowedException : BaseException("자기 자신은 추방할 수 없습니다. 나가기를 사용하세요.")
