package com.nector.userservice.chat;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** A direct chat, a group or a channel. People are identified by a chat key such as U12 (see {@link ChatKind}). */
@Entity
@Table(name = "chat_conversations")
@Getter
@Setter
@NoArgsConstructor
public class ChatConversation {

    public static final String DIRECT = "DIRECT";
    public static final String GROUP = "GROUP";
    public static final String CHANNEL = "CHANNEL";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 8)
    private String kind;

    /** Groups and channels only. */
    @Column(length = 100)
    private String name;

    /** Direct chats only: the two keys, sorted, so that a pair has one conversation. */
    @Column(name = "direct_key", length = 50, unique = true)
    private String directKey;

    @Column(name = "created_by", nullable = false, length = 24)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "last_message_at", nullable = false)
    private Instant lastMessageAt;
}
