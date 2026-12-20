package com.mirante.persistence.repository;

import com.mirante.persistence.entity.Snapshot;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SnapshotRepository extends JpaRepository<Snapshot, UUID> {}
