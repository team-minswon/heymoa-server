package com.heymoa.note.application

import com.heymoa.note.domain.Folder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetFolderService(private val folderRepository: FolderRepository) {
    @Transactional(readOnly = true)
    operator fun invoke(id: String): Folder? = folderRepository.findById(id)
}
