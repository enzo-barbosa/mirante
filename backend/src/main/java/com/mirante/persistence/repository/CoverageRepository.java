package com.mirante.persistence.repository;

import com.mirante.persistence.entity.Coverage;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CoverageRepository extends JpaRepository<Coverage, UUID> {}
