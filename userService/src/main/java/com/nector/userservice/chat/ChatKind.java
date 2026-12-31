package com.nector.userservice.chat;

/** The three login tables. Their ids overlap, so a person in chat is a letter and an id: U12, S4, D7. */
public enum ChatKind {
    USER("U"),
    SALESPERSON("S"),
    DISTRIBUTOR("D");

    private final String letter;

    ChatKind(String letter) {
        this.letter = letter;
    }

    String key(Long id) {
        return letter + id;
    }
}
