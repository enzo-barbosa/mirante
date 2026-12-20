package com.mirante.persistence.repository;

import com.mirante.persistence.entity.Project;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectRepository extends JpaRepository<Project, UUID> {
  List<Project> findByOwnerIdOrderByCreatedAtAscIdAsc(UUID ownerId);

  long countByOwnerId(UUID ownerId);
}
