package com.nector.userservice.chat;

import com.nector.userservice.auth.AuthPrincipal;
import com.nector.userservice.auth.CurrentActor;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Turns a sign-in into a chat person. Chat checks this itself on every call, whether or not
 * app.security.enforce is switched on, and never takes the caller's identity from the request body or URL.
 */
@Component
@RequiredArgsConstructor
public class ChatSignIn {

    public static final String HEADER = "X-Chat-Token";

    private final ChatDirectory directory;
    private final ChatTokens tokens;

    /** The caller of the current request: a staff or salesperson session, or else a distributor's chat token. */
    ChatUser require(String chatToken) {
        return CurrentActor.get().map(this::of)
                .orElseGet(() -> tokens.verify(chatToken).flatMap(c -> distributor(c.distributorId())))
                .orElseThrow(ChatException::signIn);
    }

    Optional<ChatUser> of(AuthPrincipal actor) {
        ChatKind kind = actor.isStaff() ? ChatKind.USER : ChatKind.SALESPERSON;
        boolean admin = actor.isStaff() && actor.admin();
        boolean hr = actor.isStaff() && actor.role() != null && (actor.role().equals("HR") || actor.role().startsWith("HR_"));
        return Optional.of(new ChatUser(kind.key(actor.accountId()), actor.name(), admin || hr, admin));
    }

    /** Looked up each time, so that switching a distributor off ends their chat access. */
    Optional<ChatUser> distributor(Long id) {
        String key = ChatKind.DISTRIBUTOR.key(id);
        return Optional.ofNullable(directory.everyone().get(key))
                .filter(ChatDirectory.Person::active)
                .map(p -> new ChatUser(key, p.name(), false, false));
    }
}
