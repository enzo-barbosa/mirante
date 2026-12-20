package com.example.res.repository;

import com.example.res.domain.Account;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface AccountRepository extends JpaRepository<Account, Long> {
  List<Account> findByName(String name);

  @Query("/* consulta */ select a from Account a where a.name = :name")
  List<Account> findActive();

  @Query(value = "delete from account where id = ?1", nativeQuery = true)
  @Modifying
  int purgeNative(Long id);
}
