package com.nector.userservice.chat;

import com.nector.userservice.chat.ChatViews.Access;
import com.nector.userservice.chat.ChatViews.Conversation;
import com.nector.userservice.chat.ChatViews.FileView;
import com.nector.userservice.chat.ChatViews.Me;
import com.nector.userservice.chat.ChatViews.Member;
import com.nector.userservice.chat.ChatViews.Message;
import com.nector.userservice.chat.ChatViews.Version;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The rules. Only members see or write a conversation; an admin reads everything through the separate, logged admin
 * methods. Nothing is ever deleted, and only the sender can edit a message.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class ChatService {

    private final ChatConversationRepository conversations;
    private final ChatMemberRepository members;
    private final ChatMessageRepository messages;
    private final ChatMessageVersionRepository versions;
    private final ChatAdminAccessRepository accessLog;
    private final ChatDirectory directory;
    private final ApplicationEventPublisher events;

    public Me me(ChatUser me) {
        return new Me(me.key(), me.canCreateChannels(), me.canReadAll());
    }

    public List<ChatDirectory.Person> people(ChatUser me) {
        return directory.everyone().values().stream()
                .filter(p -> p.active() && !p.userId().equals(me.key()))
                .sorted(Comparator.comparing(ChatDirectory.Person::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    // ---- conversations ----

    public List<Conversation> mine(ChatUser me) {
        List<Long> ids = members.findByUserKey(me.key()).stream().map(ChatMember::getConversationId).toList();
        return conversations.findByIdInOrderByLastMessageAtDesc(ids).stream().map(c -> view(c, me)).toList();
    }

    /** The direct chat with someone, created on first use. */
    public Conversation direct(ChatUser me, String other) {
        if (me.key().equals(other)) {
            throw ChatException.invalid("Pick someone else, not yourself.");
        }
        requirePeople(List.of(other));
        String key = me.key().compareTo(other) < 0 ? me.key() + ":" + other : other + ":" + me.key();
        ChatConversation conversation = conversations.findByDirectKey(key).orElseGet(() -> {
            ChatConversation created = newConversation(ChatConversation.DIRECT, null, key, me);
            join(created.getId(), me.key());
            join(created.getId(), other);
            return created;
        });
        return view(conversation, me);
    }

    public Conversation create(ChatUser me, String kind, String name, List<String> memberIds) {
        if (ChatConversation.CHANNEL.equals(kind) && !me.canCreateChannels()) {
            throw ChatException.forbidden();
        }
        requirePeople(memberIds);
        ChatConversation conversation = newConversation(kind, name.strip(), null, me);
        Set<String> joining = new LinkedHashSet<>(memberIds);
        joining.add(me.key());
        joining.forEach(k -> join(conversation.getId(), k));
        changed(conversation.getId(), joining);
        return view(conversation, me);
    }

    public Conversation rename(ChatUser me, Long id, String name) {
        ChatConversation conversation = requireManageable(me, id);
        conversation.setName(name.strip());
        changed(id, keys(id));
        return view(conversation, me);
    }

    /** Groups: any member adds. Channels: admin and HR. */
    public Conversation addMembers(ChatUser me, Long id, List<String> memberIds) {
        ChatConversation conversation = requireManageable(me, id);
        requirePeople(memberIds);
        new LinkedHashSet<>(memberIds).forEach(k -> join(id, k));
        changed(id, keys(id));
        return view(conversation, me);
    }

    /** Leaving is always allowed. Removing someone else: the group's creator, or admin and HR for channels. */
    public void removeMember(ChatUser me, Long id, String userKey) {
        ChatConversation conversation = requireMember(me, id);
        if (ChatConversation.DIRECT.equals(conversation.getKind())
                || (!userKey.equals(me.key()) && !canManage(conversation, me))) {
            throw ChatException.forbidden();
        }
        List<String> told = keys(id);
        members.findByConversationIdAndUserKey(id, userKey).ifPresent(members::delete);
        changed(id, told);
    }

    // ---- messages ----

    @Transactional(readOnly = true)
    public List<Message> history(ChatUser me, Long id, Long before) {
        requireMember(me, id);
        return page(id, before).stream().map(m -> view(m, null)).toList();
    }

    /** Throws unless the caller may write here. Used before a file is uploaded. */
    @Transactional(readOnly = true)
    public void checkCanPost(ChatUser me, Long id) {
        requireMember(me, id);
    }

    public Message send(ChatUser me, Long id, String body, ChatFiles.Stored file) {
        ChatConversation conversation = requireMember(me, id);
        ChatMessage message = new ChatMessage();
        message.setConversationId(id);
        message.setSenderKey(me.key());
        message.setBody(body == null ? "" : body.strip());
        message.setCreatedAt(Instant.now());
        if (file != null) {
            message.setFilePublicId(file.publicId());
            message.setFileResourceType(file.resourceType());
            message.setFileExtension(file.extension());
            message.setFileName(file.name());
            message.setFileSize(file.size());
        }
        messages.save(message);
        conversation.setLastMessageAt(message.getCreatedAt());
        markRead(id, me.key(), message.getId());
        Message view = view(message, null);
        publish(keys(id), "message", id, view);
        return view;
    }

    public Message edit(ChatUser me, Long messageId, String body) {
        ChatMessage message = messages.findById(messageId).orElseThrow(ChatException::notFound);
        requireMember(me, message.getConversationId());
        if (!message.getSenderKey().equals(me.key())) {
            throw ChatException.forbidden();
        }
        String text = body.strip();
        if (message.getBody().equals(text)) {
            return view(message, null);
        }
        Instant now = Instant.now();
        versions.save(new ChatMessageVersion(messageId, message.getBody(), now));
        message.setBody(text);
        message.setEditedAt(now);
        Message view = view(message, null);
        publish(keys(message.getConversationId()), "edited", message.getConversationId(), view);
        return view;
    }

    public void read(ChatUser me, Long id) {
        requireMember(me, id);
        messages.findTopByConversationIdOrderByIdDesc(id).ifPresent(m -> markRead(id, me.key(), m.getId()));
    }

    /** The message whose file the caller wants: a member of its conversation, or an admin (which is logged). */
    public ChatMessage fileMessage(ChatUser me, Long messageId) {
        ChatMessage message = messages.findById(messageId).orElseThrow(ChatException::notFound);
        if (message.getFilePublicId() == null) {
            throw ChatException.notFound();
        }
        if (members.findByConversationIdAndUserKey(message.getConversationId(), me.key()).isEmpty()) {
            if (!me.canReadAll()) {
                throw ChatException.notFound();
            }
            log(me, message.getConversationId());
        }
        return message;
    }

    // ---- admin: read everything, leave a trace ----

    public List<Conversation> adminConversations(ChatUser me) {
        requireAdmin(me);
        log(me, null);
        return conversations.findAllByOrderByLastMessageAtDesc().stream().map(c -> view(c, null)).toList();
    }

    public List<Message> adminHistory(ChatUser me, Long id, Long before) {
        requireAdmin(me);
        conversations.findById(id).orElseThrow(ChatException::notFound);
        log(me, id);
        List<ChatMessage> page = page(id, before);
        Map<Long, List<Version>> old = versions.findByMessageIdInOrderById(page.stream().map(ChatMessage::getId).toList())
                .stream().collect(Collectors.groupingBy(ChatMessageVersion::getMessageId,
                        Collectors.mapping(v -> new Version(v.getBody(), v.getReplacedAt()), Collectors.toList())));
        return page.stream().map(m -> view(m, old.getOrDefault(m.getId(), List.of()))).toList();
    }

    @Transactional(readOnly = true)
    public List<Access> accessLog(ChatUser me) {
        requireAdmin(me);
        return accessLog.findTop200ByOrderByIdDesc().stream()
                .map(a -> new Access(name(a.getAdminKey()), a.getConversationId(),
                        a.getConversationId() == null ? null : conversations.findById(a.getConversationId())
                                .map(c -> title(c, null)).orElse(null),
                        a.getOpenedAt()))
                .toList();
    }

    // ---- helpers ----

    private ChatConversation newConversation(String kind, String name, String directKey, ChatUser me) {
        ChatConversation conversation = new ChatConversation();
        conversation.setKind(kind);
        conversation.setName(name);
        conversation.setDirectKey(directKey);
        conversation.setCreatedBy(me.key());
        conversation.setCreatedAt(Instant.now());
        conversation.setLastMessageAt(conversation.getCreatedAt());
        return conversations.save(conversation);
    }

    /** Someone who joins later starts with nothing unread. */
    private void join(Long conversationId, String key) {
        if (members.findByConversationIdAndUserKey(conversationId, key).isEmpty()) {
            long newest = messages.findTopByConversationIdOrderByIdDesc(conversationId).map(ChatMessage::getId).orElse(0L);
            members.save(new ChatMember(conversationId, key, newest));
        }
    }

    private void markRead(Long conversationId, String key, long messageId) {
        members.findByConversationIdAndUserKey(conversationId, key)
                .ifPresent(m -> m.setLastReadId(Math.max(m.getLastReadId(), messageId)));
    }

    private List<String> keys(Long conversationId) {
        return members.findByConversationId(conversationId).stream().map(ChatMember::getUserKey).toList();
    }

    /** The newest 50 messages older than {@code before}, oldest first. */
    private List<ChatMessage> page(Long conversationId, Long before) {
        List<ChatMessage> page = new ArrayList<>(messages.findTop50ByConversationIdAndIdLessThanOrderByIdDesc(
                conversationId, before == null ? Long.MAX_VALUE : before));
        Collections.reverse(page);
        return page;
    }

    private void log(ChatUser me, Long conversationId) {
        accessLog.save(new ChatAdminAccess(me.key(), conversationId, Instant.now()));
    }

    private void requireAdmin(ChatUser me) {
        if (!me.canReadAll()) {
            throw ChatException.forbidden();
        }
    }

    private void requirePeople(List<String> keys) {
        Map<String, ChatDirectory.Person> everyone = directory.everyone();
        if (!keys.stream().allMatch(k -> everyone.containsKey(k) && everyone.get(k).active())) {
            throw ChatException.invalid("Someone you picked is no longer available.");
        }
    }

    /** Not found, not "forbidden", for a non-member: they should not learn that it exists. */
    private ChatConversation requireMember(ChatUser me, Long id) {
        ChatConversation conversation = conversations.findById(id).orElseThrow(ChatException::notFound);
        if (members.findByConversationIdAndUserKey(id, me.key()).isEmpty()) {
            throw ChatException.notFound();
        }
        return conversation;
    }

    /** May add people and rename: any member of a group, admin and HR for a channel, nobody for a direct chat. */
    private ChatConversation requireManageable(ChatUser me, Long id) {
        ChatConversation conversation = requireMember(me, id);
        if (ChatConversation.DIRECT.equals(conversation.getKind())
                || (ChatConversation.CHANNEL.equals(conversation.getKind()) && !me.canCreateChannels())) {
            throw ChatException.forbidden();
        }
        return conversation;
    }

    /** May remove other people. */
    private static boolean canManage(ChatConversation c, ChatUser me) {
        return switch (c.getKind()) {
            case ChatConversation.GROUP -> c.getCreatedBy().equals(me.key());
            case ChatConversation.CHANNEL -> me.canCreateChannels();
            default -> false;
        };
    }

    private String name(String key) {
        ChatDirectory.Person person = directory.everyone().get(key);
        return person == null ? "Former member" : person.name();
    }

    /** A direct chat is titled after the other person; for the admin, after both. */
    private String title(ChatConversation c, ChatUser viewer) {
        if (!ChatConversation.DIRECT.equals(c.getKind())) {
            return c.getName();
        }
        return keys(c.getId()).stream()
                .filter(k -> viewer == null || !k.equals(viewer.key()))
                .map(this::name)
                .sorted()
                .collect(Collectors.joining(" & "));
    }

    /** {@code viewer} is null in the admin view. */
    private Conversation view(ChatConversation c, ChatUser viewer) {
        List<Member> list = keys(c.getId()).stream()
                .map(k -> new Member(k, name(k)))
                .sorted(Comparator.comparing(Member::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        long unread = viewer == null ? 0 : members.findByConversationIdAndUserKey(c.getId(), viewer.key())
                .map(m -> messages.countByConversationIdAndIdGreaterThanAndSenderKeyNot(
                        c.getId(), m.getLastReadId(), viewer.key()))
                .orElse(0L);
        return new Conversation(c.getId(), c.getKind(), title(c, viewer), list,
                messages.findTopByConversationIdOrderByIdDesc(c.getId()).map(m -> view(m, null)).orElse(null),
                unread, viewer != null && canManage(c, viewer));
    }

    private Message view(ChatMessage m, List<Version> old) {
        FileView file = m.getFilePublicId() == null ? null
                : new FileView(m.getFileName(), m.getFileSize() == null ? 0 : m.getFileSize());
        return new Message(m.getId(), m.getConversationId(), m.getSenderKey(), name(m.getSenderKey()), m.getBody(),
                m.getCreatedAt(), m.getEditedAt(), file, old);
    }

    private void changed(Long conversationId, Collection<String> to) {
        events.publishEvent(new ChatEvent(to, Map.of("type", "conversation", "conversationId", conversationId)));
    }

    private void publish(Collection<String> to, String type, Long conversationId, Message message) {
        events.publishEvent(new ChatEvent(to,
                Map.of("type", type, "conversationId", conversationId, "message", message)));
    }
}
