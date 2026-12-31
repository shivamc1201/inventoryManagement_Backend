package com.nector.userservice.chat;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface ChatMessageVersionRepository extends JpaRepository<ChatMessageVersion, Long> {

    List<ChatMessageVersion> findByMessageIdInOrderById(Collection<Long> messageIds);
}
