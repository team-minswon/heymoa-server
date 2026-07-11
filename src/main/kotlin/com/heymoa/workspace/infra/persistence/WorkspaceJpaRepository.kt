package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.Workspace
import org.springframework.data.jpa.repository.JpaRepository

interface WorkspaceJpaRepository : JpaRepository<Workspace, String>
