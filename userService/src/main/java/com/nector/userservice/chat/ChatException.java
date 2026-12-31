package com.nector.userservice.chat;

import org.springframework.http.HttpStatus;

/** A refusal whose message is safe to show the person. */
public class ChatException extends RuntimeException {

    private final HttpStatus status;

    ChatException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    HttpStatus status() {
        return status;
    }

    static ChatException signIn() {
        return new ChatException(HttpStatus.UNAUTHORIZED, "Please sign out and sign in again to use chat.");
    }

    static ChatException notFound() {
        return new ChatException(HttpStatus.NOT_FOUND, "That conversation or message was not found.");
    }

    static ChatException forbidden() {
        return new ChatException(HttpStatus.FORBIDDEN, "You are not permitted to do this.");
    }

    static ChatException invalid(String message) {
        return new ChatException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }
}
