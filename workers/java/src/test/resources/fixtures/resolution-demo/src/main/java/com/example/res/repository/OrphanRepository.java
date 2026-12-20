package com.example.res.repository;

import com.example.res.domain.Orphan;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface OrphanRepository extends JpaRepository<Orphan, Long> {}
