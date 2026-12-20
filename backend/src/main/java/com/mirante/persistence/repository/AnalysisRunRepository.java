package com.mirante.persistence.repository;

import com.mirante.persistence.entity.AnalysisRun;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AnalysisRunRepository extends JpaRepository<AnalysisRun, UUID> {

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select r from AnalysisRun r where r.id = :id")
  Optional<AnalysisRun> findByIdForUpdate(@Param("id") UUID id);
}
