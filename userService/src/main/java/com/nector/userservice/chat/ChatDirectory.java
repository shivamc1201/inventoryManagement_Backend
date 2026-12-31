package com.nector.userservice.chat;

import com.nector.userservice.common.UserStatus;
import com.nector.userservice.interceptors.distributor.model.DistributorStatus;
import com.nector.userservice.interceptors.distributor.repository.DistributorRepository;
import com.nector.userservice.repository.SalesPersonRepository;
import com.nector.userservice.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Everyone who can sign in: staff, salespeople and distributors. Kept for a short while between reads. */
@Component
@RequiredArgsConstructor
public class ChatDirectory {

    private static final Duration KEEP = Duration.ofSeconds(30);

    /** {@code label} tells people of the same name apart: the role, or "Distributor". */
    public record Person(String userId, String name, String label, boolean active) {
    }

    private record Cached(Map<String, Person> people, Instant until) {
    }

    private final UserRepository users;
    private final SalesPersonRepository salesPersons;
    private final DistributorRepository distributors;
    private volatile Cached cached;

    /** Includes people who have since been switched off, so that their old messages still show a name. */
    Map<String, Person> everyone() {
        Cached current = cached;
        if (current != null && Instant.now().isBefore(current.until())) {
            return current.people();
        }
        Map<String, Person> people = new LinkedHashMap<>();
        users.findAll().forEach(u -> add(people, ChatKind.USER.key(u.getId()),
                u.getFirstName() + " " + u.getLastName(), u.getRoleType(), u.getStatus() == UserStatus.ACTIVE));
        salesPersons.findAll().forEach(s -> add(people, ChatKind.SALESPERSON.key(s.getId()), s.getName(),
                String.valueOf(s.getRole()),
                s.getStatus() == UserStatus.ACTIVE && !Boolean.FALSE.equals(s.getActive())));
        distributors.findAll().forEach(d -> add(people, ChatKind.DISTRIBUTOR.key(d.getId()),
                d.getFirstName() + " " + d.getLastName(), "Distributor", d.getStatus() == DistributorStatus.ACTIVE));
        cached = new Cached(people, Instant.now().plus(KEEP));
        return people;
    }

    private static void add(Map<String, Person> people, String key, String name, String label, boolean active) {
        String shown = name == null || name.isBlank() ? "Unnamed" : name.strip();
        people.put(key, new Person(key, shown, label == null ? "" : label.replace('_', ' '), active));
    }
}
