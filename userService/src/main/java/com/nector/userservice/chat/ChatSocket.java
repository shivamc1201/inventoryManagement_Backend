package com.nector.userservice.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.nector.userservice.auth.AccessTokenService;
import com.nector.userservice.auth.SessionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pushes changes to open apps. The first thing a connection sends is {"token": "..."} (a session's access token) or
 * {"chatToken": "..."} (a distributor's); until then it receives nothing. It is closed when that token expires, and
 * the app reconnects with a fresh one. Sending a message is an ordinary HTTP request, never this socket. One server
 * only: connections are held in memory.
 */
@Configuration
@EnableWebSocket
@Lazy(false)
@Slf4j
public class ChatSocket extends TextWebSocketHandler implements WebSocketConfigurer {

    private static final Duration SIGN_IN_WITHIN = Duration.ofSeconds(10);
    /** A distributor's token is long-lived, so reconnect often enough for a switched-off account to drop. */
    private static final Duration DISTRIBUTOR_CONNECTION = Duration.ofMinutes(10);
    private static final CloseStatus UNAUTHORIZED = new CloseStatus(4401, "unauthorized");

    /** {@code userKey} is null until the token has been checked. */
    private record Connection(WebSocketSession session, String userKey, Instant closeAt) {
    }

    private final Map<String, Connection> connections = new ConcurrentHashMap<>();
    private final ObjectMapper json = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final SessionService sessions;
    private final AccessTokenService accessTokens;
    private final ChatTokens chatTokens;
    private final ChatSignIn signIn;

    public ChatSocket(SessionService sessions, AccessTokenService accessTokens, ChatTokens chatTokens,
                      ChatSignIn signIn) {
        this.sessions = sessions;
        this.accessTokens = accessTokens;
        this.chatTokens = chatTokens;
        this.signIn = signIn;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Any origin: nothing here relies on cookies, the token in the first message is what authorizes.
        registry.addHandler(this, "/api/chat/live").setAllowedOriginPatterns("*");
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        connections.put(session.getId(), new Connection(new ConcurrentWebSocketSessionDecorator(session, 5000, 1 << 20),
                null, Instant.now().plus(SIGN_IN_WITHIN)));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        Connection c = connections.get(session.getId());
        if (c == null || c.userKey() != null) {
            return;
        }
        try {
            var hello = json.readTree(message.getPayload());
            Connection signedIn;
            if (hello.hasNonNull("token")) {
                String token = hello.get("token").asText();
                ChatUser user = sessions.resolve(token).flatMap(signIn::of).orElseThrow(ChatException::signIn);
                signedIn = new Connection(c.session(), user.key(), accessTokens.verify(token).claims().expiresAt());
            } else {
                ChatTokens.Claim claim = chatTokens.verify(hello.path("chatToken").asText())
                        .orElseThrow(ChatException::signIn);
                ChatUser user = signIn.distributor(claim.distributorId()).orElseThrow(ChatException::signIn);
                Instant recheck = Instant.now().plus(DISTRIBUTOR_CONNECTION);
                signedIn = new Connection(c.session(), user.key(),
                        claim.expiresAt().isBefore(recheck) ? claim.expiresAt() : recheck);
            }
            connections.put(session.getId(), signedIn);
            c.session().sendMessage(new TextMessage("{\"type\":\"ready\"}"));
        } catch (IOException | RuntimeException e) {
            session.close(UNAUTHORIZED);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        connections.remove(session.getId());
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void push(ChatEvent event) {
        TextMessage out;
        try {
            out = new TextMessage(json.writeValueAsString(event.payload()));
        } catch (IOException e) {
            log.warn("Could not write a chat event ({})", e.getClass().getSimpleName());
            return;
        }
        connections.values().stream()
                .filter(c -> c.userKey() != null && event.to().contains(c.userKey()))
                .filter(c -> Instant.now().isBefore(c.closeAt()))
                .forEach(c -> send(c, out));
    }

    /** Drops connections that never signed in or whose token ran out, and keeps the rest alive through proxies. */
    @Scheduled(fixedDelay = 5000)
    public void sweep() {
        for (Connection c : connections.values()) {
            if (Instant.now().isAfter(c.closeAt())) {
                connections.remove(c.session().getId());
                try {
                    c.session().close(UNAUTHORIZED);
                } catch (IOException e) {
                    log.debug("Closing a live connection failed ({})", e.getClass().getSimpleName());
                }
            } else {
                send(c, new PingMessage());
            }
        }
    }

    private void send(Connection c, WebSocketMessage<?> message) {
        try {
            c.session().sendMessage(message);
        } catch (IOException | RuntimeException e) {
            connections.remove(c.session().getId());
            log.debug("Dropped a live connection ({})", e.getClass().getSimpleName());
        }
    }
}
