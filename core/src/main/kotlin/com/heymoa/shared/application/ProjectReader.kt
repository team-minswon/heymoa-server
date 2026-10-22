package com.heymoa.shared.application

import com.heymoa.shared.domain.ProjectView

/**
 * 프로젝트 조회 포트. 노트·전사·분석이 프로젝트를 거꾸로 import 하지 않고 읽는 자리다.
 *
 * 읽기 전용이고 엔티티를 돌려주지 않는다. 구현은 `project` 에 하나뿐이지만 후방 의존을 끊으려고 둔다
 * (rule `architecture`). 삭제가 승인과 경합할 때는 프로젝트 → 노트 순서로 잠급니다.
 */
interface ProjectReader {
    fun findById(id: String): ProjectView?

    fun findByIdForUpdate(id: String): ProjectView?

    /** `FOR SHARE`. 노트 생성끼리는 막지 않고 프로젝트 삭제(`FOR UPDATE`)와만 직렬화한다(APP-1389). */
    fun findByIdForShare(id: String): ProjectView?
}
