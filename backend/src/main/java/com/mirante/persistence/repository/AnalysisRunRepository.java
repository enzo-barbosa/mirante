package com.mirante.persistence.repository;

import com.mirante.persistence.entity.AnalysisRun;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnalysisRunRepository extends JpaRepository<AnalysisRun, UUID> {}
