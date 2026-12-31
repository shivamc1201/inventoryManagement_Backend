package com.nector.userservice.chat;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** The id gives the order of messages. A file lives in Cloudinary; only what is needed to fetch it is kept here. */
@Entity
@Table(name = "chat_messages",
        indexes = @Index(name = "idx_chat_messages_conversation", columnList = "conversation_id, id"))
@Getter
@Setter
@NoArgsConstructor
public class ChatMessage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "conversation_id", nullable = false)
    private Long conversationId;

    @Column(name = "sender_key", nullable = false, length = 24)
    private String senderKey;

    @Column(nullable = false, length = 4000)
    private String body;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "edited_at")
    private Instant editedAt;

    @Column(name = "file_public_id", length = 255)
    private String filePublicId;

    @Column(name = "file_resource_type", length = 10)
    private String fileResourceType;

    @Column(name = "file_extension", length = 10)
    private String fileExtension;

    @Column(name = "file_name", length = 200)
    private String fileName;

    @Column(name = "file_size")
    private Long fileSize;
}
