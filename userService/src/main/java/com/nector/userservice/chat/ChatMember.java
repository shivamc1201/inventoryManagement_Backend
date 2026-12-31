package com.nector.userservice.chat;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "chat_members",
        uniqueConstraints = @UniqueConstraint(columnNames = {"conversation_id", "user_key"}),
        indexes = @Index(name = "idx_chat_members_user", columnList = "user_key"))
@Getter
@Setter
@NoArgsConstructor
public class ChatMember {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "conversation_id", nullable = false)
    private Long conversationId;

    @Column(name = "user_key", nullable = false, length = 24)
    private String userKey;

    /** The newest message this person has seen. */
    @Column(name = "last_read_id", nullable = false)
    private long lastReadId;

    ChatMember(Long conversationId, String userKey, long lastReadId) {
        this.conversationId = conversationId;
        this.userKey = userKey;
        this.lastReadId = lastReadId;
    }
}
