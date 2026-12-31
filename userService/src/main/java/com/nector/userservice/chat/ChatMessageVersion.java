package com.nector.userservice.chat;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** What a message said before an edit. Read by the admin view only. */
@Entity
@Table(name = "chat_message_versions",
        indexes = @Index(name = "idx_chat_versions_message", columnList = "message_id"))
@Getter
@NoArgsConstructor
public class ChatMessageVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "message_id", nullable = false)
    private Long messageId;

    @Column(nullable = false, length = 4000)
    private String body;

    @Column(name = "replaced_at", nullable = false)
    private Instant replacedAt;

    ChatMessageVersion(Long messageId, String body, Instant replacedAt) {
        this.messageId = messageId;
        this.body = body;
        this.replacedAt = replacedAt;
    }
}
