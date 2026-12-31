package com.nector.userservice.chat;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Every time an admin looks at other people's chat. */
@Entity
@Table(name = "chat_admin_access")
@Getter
@NoArgsConstructor
public class ChatAdminAccess {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "admin_key", nullable = false, length = 24)
    private String adminKey;

    /** Null means the list of all conversations. */
    @Column(name = "conversation_id")
    private Long conversationId;

    @Column(name = "opened_at", nullable = false)
    private Instant openedAt;

    ChatAdminAccess(String adminKey, Long conversationId, Instant openedAt) {
        this.adminKey = adminKey;
        this.conversationId = conversationId;
        this.openedAt = openedAt;
    }
}
