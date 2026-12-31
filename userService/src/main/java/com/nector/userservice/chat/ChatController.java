package com.nector.userservice.chat;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    public record DirectRequest(@NotBlank String userId) {
    }

    public record CreateRequest(@NotNull @Pattern(regexp = "GROUP|CHANNEL") String kind,
                                @NotBlank @Size(max = 100) String name,
                                @NotNull @Size(max = 500) List<@NotNull String> memberIds) {
    }

    public record RenameRequest(@NotBlank @Size(max = 100) String name) {
    }

    public record MembersRequest(@NotEmpty @Size(max = 500) List<@NotNull String> memberIds) {
    }

    public record BodyRequest(@NotBlank @Size(max = 4000) String body) {
    }

    private final ChatService chat;
    private final ChatFiles files;
    private final ChatSignIn signIn;

    @GetMapping("/me")
    public ChatViews.Me me(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token) {
        return chat.me(signIn.require(token));
    }

    @GetMapping("/people")
    public List<ChatDirectory.Person> people(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token) {
        return chat.people(signIn.require(token));
    }

    @GetMapping("/conversations")
    public List<ChatViews.Conversation> conversations(
            @RequestHeader(name = ChatSignIn.HEADER, required = false) String token) {
        return chat.mine(signIn.require(token));
    }

    @PostMapping("/conversations/direct")
    public ChatViews.Conversation direct(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token,
                                         @Valid @RequestBody DirectRequest request) {
        return chat.direct(signIn.require(token), request.userId());
    }

    @PostMapping("/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    public ChatViews.Conversation create(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token,
                                         @Valid @RequestBody CreateRequest request) {
        return chat.create(signIn.require(token), request.kind(), request.name(), request.memberIds());
    }

    @PutMapping("/conversations/{id}")
    public ChatViews.Conversation rename(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token,
                                         @PathVariable Long id, @Valid @RequestBody RenameRequest request) {
        return chat.rename(signIn.require(token), id, request.name());
    }

    @PostMapping("/conversations/{id}/members")
    public ChatViews.Conversation addMembers(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token,
                                             @PathVariable Long id, @Valid @RequestBody MembersRequest request) {
        return chat.addMembers(signIn.require(token), id, request.memberIds());
    }

    @DeleteMapping("/conversations/{id}/members/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMember(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token,
                             @PathVariable Long id, @PathVariable String userId) {
        chat.removeMember(signIn.require(token), id, userId);
    }

    @GetMapping("/conversations/{id}/messages")
    public List<ChatViews.Message> history(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token,
                                           @PathVariable Long id, @RequestParam(required = false) Long before) {
        return chat.history(signIn.require(token), id, before);
    }

    @PostMapping("/conversations/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public ChatViews.Message send(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token,
                                  @PathVariable Long id, @Valid @RequestBody BodyRequest request) {
        return chat.send(signIn.require(token), id, request.body(), null);
    }

    @PostMapping(value = "/conversations/{id}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ChatViews.Message sendFile(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token,
                                      @PathVariable Long id, @RequestParam("file") MultipartFile file,
                                      @RequestParam(required = false) String body) {
        ChatUser me = signIn.require(token);
        if (body != null && body.length() > 4000) {
            throw ChatException.invalid("The message is too long.");
        }
        chat.checkCanPost(me, id);
        // Outside the database transaction: an upload can take a while.
        return chat.send(me, id, body, files.upload(file));
    }

    @GetMapping("/messages/{id}/file")
    public ChatViews.Link file(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token,
                               @PathVariable Long id) {
        return new ChatViews.Link(files.link(chat.fileMessage(signIn.require(token), id)));
    }

    @PutMapping("/messages/{id}")
    public ChatViews.Message edit(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token,
                                  @PathVariable Long id, @Valid @RequestBody BodyRequest request) {
        return chat.edit(signIn.require(token), id, request.body());
    }

    @PostMapping("/conversations/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token, @PathVariable Long id) {
        chat.read(signIn.require(token), id);
    }

    @GetMapping("/admin/conversations")
    public List<ChatViews.Conversation> adminConversations(
            @RequestHeader(name = ChatSignIn.HEADER, required = false) String token) {
        return chat.adminConversations(signIn.require(token));
    }

    @GetMapping("/admin/conversations/{id}/messages")
    public List<ChatViews.Message> adminHistory(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token,
                                                @PathVariable Long id, @RequestParam(required = false) Long before) {
        return chat.adminHistory(signIn.require(token), id, before);
    }

    @GetMapping("/admin/access-log")
    public List<ChatViews.Access> accessLog(@RequestHeader(name = ChatSignIn.HEADER, required = false) String token) {
        return chat.accessLog(signIn.require(token));
    }

    /** Ahead of the application-wide handlers, so that chat refusals keep their status. */
    @RestControllerAdvice(assignableTypes = ChatController.class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    static class Refusals {

        @ExceptionHandler(ChatException.class)
        ResponseEntity<Map<String, Object>> refused(ChatException e) {
            return ResponseEntity.status(e.status()).body(Map.of("message", e.getMessage()));
        }
    }
}
