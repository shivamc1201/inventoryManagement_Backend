package com.nector.userservice.chat;

import java.time.Instant;
import java.util.List;

/** What the chat API returns. */
public final class ChatViews {

    private ChatViews() {
    }

    public record Me(String userId, boolean canCreateChannels, boolean canReadAll) {
    }

    public record Member(String userId, String name) {
    }

    public record FileView(String name, long size) {
    }

    public record Version(String body, Instant replacedAt) {
    }

    /** {@code versions} is sent to the admin view only. */
    public record Message(Long id, Long conversationId, String senderId, String senderName, String body,
                          Instant createdAt, Instant editedAt, FileView file, List<Version> versions) {
    }

    public record Conversation(Long id, String kind, String name, List<Member> members, Message lastMessage,
                               long unread, boolean canManage) {
    }

    public record Access(String admin, Long conversationId, String conversation, Instant at) {
    }

    public record Link(String url) {
    }
}
