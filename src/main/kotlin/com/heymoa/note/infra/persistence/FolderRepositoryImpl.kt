package com.heymoa.note.infra.persistence

import com.heymoa.note.application.FolderRepository
import com.heymoa.note.domain.Folder
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class FolderRepositoryImpl(private val folderJpaRepository: FolderJpaRepository) : FolderRepository {
    override fun findById(id: String): Folder? = folderJpaRepository.findByIdOrNull(id)
}
