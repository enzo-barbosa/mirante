package com.example.demo.repository;

import com.example.demo.domain.ChatMessage;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ChatRepository extends JpaRepository<ChatMessage, Long> {
  List<ChatMessage> findByTitle(String title);
}
