package com.example.rules.repository;

import com.example.rules.domain.Order;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {
  List<Order> findByStatus(String status);

  Page<Order> findPage(Pageable pageable);

  Slice<Order> findSlice(Pageable pageable);

  @Query("select o from Order o join fetch o.items where o.id = :id")
  Optional<Order> findWithItems(@Param("id") Long id);

  @EntityGraph(attributePaths = "items")
  List<Order> findWithGraph(Sort sort);

  @Query(value = "select * from orders limit 10", nativeQuery = true)
  List<Order> findLimited();

  List<Order> findTop5ByStatus(String status);

  List<Order> findFirstByStatus(String status);
}
