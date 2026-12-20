package com.mirante.persistence.repository;

import com.mirante.persistence.entity.AppUser;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {
  Optional<AppUser> findByGoogleSub(String googleSub);
}
