package com.nector.userservice.chat;

import java.util.Collection;
import java.util.Map;

/** Told to the live connections of these people once the change is saved. */
public record ChatEvent(Collection<String> to, Map<String, Object> payload) {
}
