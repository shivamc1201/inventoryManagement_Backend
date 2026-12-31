package com.nector.userservice.chat;

/** The signed-in person, as established by the server. */
public record ChatUser(String key, String name, boolean canCreateChannels, boolean canReadAll) {
}
