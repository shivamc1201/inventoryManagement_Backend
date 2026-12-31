package com.nector.userservice.chat;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Chat files, kept in the same Cloudinary account as the invoices, but uploaded as "authenticated": the stored
 * address does not open by itself. A download link is made on request and stops working after five minutes.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChatFiles {

    static final long MAX_BYTES = 10L * 1024 * 1024;
    private static final Set<String> IMAGES = Set.of("jpg", "jpeg", "png", "gif", "webp");
    private static final Set<String> DOCUMENTS = Set.of("pdf", "doc", "docx", "xls", "xlsx");
    private static final int ATTEMPTS = 3;
    private static final long LINK_SECONDS = 300;

    public record Stored(String publicId, String resourceType, String extension, String name, long size) {
    }

    private final Cloudinary cloudinary;

    Stored upload(MultipartFile file) {
        String name = file.getOriginalFilename() == null ? "file" : file.getOriginalFilename();
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        if (name.length() > 200) {
            name = name.substring(name.length() - 200);
        }
        String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        boolean image = IMAGES.contains(extension);
        if (!image && !DOCUMENTS.contains(extension)) {
            throw ChatException.invalid("Only images, PDF, Word and Excel files can be shared.");
        }
        if (file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw ChatException.invalid("The file must be between 1 byte and 10 MB.");
        }
        String resourceType = image ? "image" : "raw";
        // A raw file's extension is part of its id; an image's is not.
        String publicId = UUID.randomUUID() + (image ? "" : "." + extension);
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw ChatException.invalid("The file could not be read.");
        }
        for (int attempt = 1; ; attempt++) {
            try {
                Map<?, ?> result = cloudinary.uploader().upload(bytes, ObjectUtils.asMap(
                        "resource_type", resourceType, "type", "authenticated", "folder", "chat",
                        "public_id", publicId));
                return new Stored(String.valueOf(result.get("public_id")), resourceType, extension, name, file.getSize());
            } catch (IOException | RuntimeException e) {
                log.warn("Chat file upload attempt {} of {} failed ({})", attempt, ATTEMPTS, e.getClass().getSimpleName());
                if (attempt == ATTEMPTS) {
                    throw new ChatException(HttpStatus.BAD_GATEWAY, "The file could not be uploaded. Please try again.");
                }
            }
        }
    }

    String link(ChatMessage message) {
        try {
            String format = "image".equals(message.getFileResourceType()) ? message.getFileExtension() : "";
            return cloudinary.privateDownload(message.getFilePublicId(), format, ObjectUtils.asMap(
                    "resource_type", message.getFileResourceType(), "type", "authenticated",
                    "expires_at", Instant.now().getEpochSecond() + LINK_SECONDS, "attachment", true));
        } catch (Exception e) {
            log.warn("Could not make a download link ({})", e.getClass().getSimpleName());
            throw new ChatException(HttpStatus.BAD_GATEWAY, "The file could not be opened. Please try again.");
        }
    }
}
