package com.nector.userservice.chat;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ChatConversationRepository extends JpaRepository<ChatConversation, Long> {

    Optional<ChatConversation> findByDirectKey(String directKey);

    List<ChatConversation> findAllByOrderByLastMessageAtDesc();

    List<ChatConversation> findByIdInOrderByLastMessageAtDesc(List<Long> ids);
}
