package com.nector.userservice.chat;

import com.nector.userservice.auth.AccessTokenService;
import com.nector.userservice.auth.AccountType;
import com.nector.userservice.auth.AuthSettings;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Who may see, change and administer a chat, and what a distributor's chat token opens. */
class ChatRulesTest {

    private final ChatConversationRepository conversations = mock(ChatConversationRepository.class);
    private final ChatMemberRepository members = mock(ChatMemberRepository.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final ChatAdminAccessRepository accessLog = mock(ChatAdminAccessRepository.class);
    private final ChatService chat = new ChatService(conversations, members, messages,
            mock(ChatMessageVersionRepository.class), accessLog, mock(ChatDirectory.class),
            mock(ApplicationEventPublisher.class));

    private final ChatUser staff = new ChatUser("U2", "Staff", false, false);

    private void conversationExists(String kind) {
        ChatConversation c = new ChatConversation();
        c.setId(1L);
        c.setKind(kind);
        c.setCreatedBy("U1");
        when(conversations.findById(1L)).thenReturn(Optional.of(c));
    }

    private void isMember(String key) {
        when(members.findByConversationIdAndUserKey(1L, key)).thenReturn(Optional.of(new ChatMember(1L, key, 0)));
    }

    private ChatMessage messageFrom(String sender) {
        ChatMessage m = new ChatMessage();
        m.setId(5L);
        m.setConversationId(1L);
        m.setSenderKey(sender);
        m.setBody("hello");
        m.setFilePublicId("chat/x");
        when(messages.findById(5L)).thenReturn(Optional.of(m));
        return m;
    }

    @Test
    void someoneOutsideAChatCannotReadWriteOrFetchItsFiles() {
        conversationExists(ChatConversation.GROUP);
        messageFrom("U1");
        assertThatThrownBy(() -> chat.history(staff, 1L, null)).isInstanceOf(ChatException.class);
        assertThatThrownBy(() -> chat.send(staff, 1L, "hi", null)).isInstanceOf(ChatException.class);
        assertThatThrownBy(() -> chat.fileMessage(staff, 5L)).isInstanceOf(ChatException.class);
        verify(messages, never()).save(any());
    }

    @Test
    void onlyTheSenderEditsAMessage() {
        conversationExists(ChatConversation.GROUP);
        isMember("U2");
        messageFrom("U1");
        assertThatThrownBy(() -> chat.edit(staff, 5L, "changed")).isInstanceOf(ChatException.class);
    }

    @Test
    void channelsAndTheAdminViewNeedTheRight() {
        assertThatThrownBy(() -> chat.create(staff, ChatConversation.CHANNEL, "News", List.of()))
                .isInstanceOf(ChatException.class);
        assertThatThrownBy(() -> chat.adminConversations(staff)).isInstanceOf(ChatException.class);
        assertThatThrownBy(() -> chat.adminHistory(staff, 1L, null)).isInstanceOf(ChatException.class);
        verifyNoInteractions(accessLog);
    }

    @Test
    void anAdminOpeningSomeoneElsesFileIsLogged() {
        messageFrom("U1");
        chat.fileMessage(new ChatUser("U9", "Admin", true, true), 5L);
        verify(accessLog).save(any());
    }

    @Test
    void aChatTokenAndAnAccessTokenAreNotAcceptedInPlaceOfEachOther() {
        AuthSettings settings = new AuthSettings("0123456789012345678901234567890123456789", "nayla-ims",
                "nayla-ims-api", Duration.ofMinutes(10), Duration.ofSeconds(30), Duration.ofSeconds(10),
                "ims_rt", true, "Lax", "", "https://example.test");
        ChatTokens chatTokens = new ChatTokens(settings, Duration.ofDays(1));
        AccessTokenService accessTokens = new AccessTokenService(settings);

        String chatToken = chatTokens.issueForDistributor(7L);
        assertThat(chatTokens.verify(chatToken)).map(ChatTokens.Claim::distributorId).contains(7L);
        assertThat(accessTokens.verify(chatToken).status()).isEqualTo(AccessTokenService.Status.INVALID);
        assertThat(chatTokens.verify(accessTokens.issue(1L, AccountType.USER, 7L).token())).isEmpty();
    }
}
