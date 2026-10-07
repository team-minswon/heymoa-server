package com.heymoa.shared.application

import com.heymoa.shared.domain.ProjectView

/**
 * 프로젝트 조회 포트. 노트·전사·분석이 프로젝트를 거꾸로 import 하지 않고 읽는 자리다.
 *
 * 읽기 전용이고 엔티티를 돌려주지 않는다. 구현은 `project` 에 하나뿐이지만 후방 의존을 끊으려고 둔다
 * (rule `architecture`). 행을 잠그지 않으므로 호출 순서(노트 잠금 → 프로젝트 읽기)는 부르는 쪽이 지킨다.
 */
interface ProjectReader {
    fun findById(id: String): ProjectView?
}
