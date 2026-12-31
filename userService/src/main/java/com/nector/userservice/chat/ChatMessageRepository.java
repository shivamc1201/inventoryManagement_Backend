package com.nector.userservice.chat;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    /** Newest first; the caller reverses it. */
    List<ChatMessage> findTop50ByConversationIdAndIdLessThanOrderByIdDesc(Long conversationId, Long before);

    Optional<ChatMessage> findTopByConversationIdOrderByIdDesc(Long conversationId);

    long countByConversationIdAndIdGreaterThanAndSenderKeyNot(Long conversationId, long after, String senderKey);
}
