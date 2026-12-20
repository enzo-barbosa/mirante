package com.mirante.persistence.repository;

import com.mirante.persistence.entity.AnalysisArtifact;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnalysisArtifactRepository extends JpaRepository<AnalysisArtifact, UUID> {
  List<AnalysisArtifact> findByRunIdOrderByKindAscProducerIdAsc(UUID runId);
}
