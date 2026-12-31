package com.nector.userservice.chat;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ChatMemberRepository extends JpaRepository<ChatMember, Long> {

    List<ChatMember> findByConversationId(Long conversationId);

    List<ChatMember> findByUserKey(String userKey);

    Optional<ChatMember> findByConversationIdAndUserKey(Long conversationId, String userKey);
}
