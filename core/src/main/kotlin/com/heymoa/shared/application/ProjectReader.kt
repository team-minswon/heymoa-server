package com.heymoa.shared.application

import com.heymoa.shared.domain.ProjectView

interface ProjectReader {
    fun findById(id: String): ProjectView?

    fun findByIdForUpdate(id: String): ProjectView?

    /** `FOR SHARE` 입니다. 노트 생성끼리는 막지 않고 프로젝트 삭제(`FOR UPDATE`)와만 직렬화합니다. */
    fun findByIdForShare(id: String): ProjectView?
}
