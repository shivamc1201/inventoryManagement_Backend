package com.nector.userservice.cloudinary;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the PDF that was uploaded when a PI, GDN or Invoice was created.
 * <p>
 * A rebuild uploads a new file and moves the document's saved link to it. The first file stays in
 * Cloudinary, because every upload gets its own name:
 * invoice_{document number}_{upload millis}_{upload millis}_{random}.pdf
 * <p>
 * This only reads from Cloudinary. No saved link or file is changed.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class OriginalPdfLocator {

    // The original is uploaded right after the record is created. The window is kept short so that a file
    // with the same document number from another time (or another environment) is never picked up.
    private static final Duration BEFORE_CREATION = Duration.ofMinutes(1);
    private static final Duration AFTER_CREATION = Duration.ofMinutes(10);
    private static final Pattern UPLOAD_TIME = Pattern.compile("_(\\d{13})_\\d{13}_[0-9a-f]{8}");

    private final Cloudinary cloudinary;

    /**
     * @return the link of the original upload. If no upload from the creation time exists (for example when
     * that upload failed and the PDF was made later), the saved link is returned.
     * @throws RuntimeException if Cloudinary can't be searched, so that a rebuilt PDF is never
     * handed out as the original without anyone knowing
     */
    public String originalUrl(String savedUrl, String documentNumber, LocalDateTime createdAt) {
        if (documentNumber == null || createdAt == null) {
            return savedUrl;
        }
        long created = createdAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        if (isUploadedAtCreation(savedUrl, created)) {
            return savedUrl;
        }

        Optional<String> original = earliestAtCreation(listUploads(savedUrl, documentNumber), created);
        if (original.isEmpty()) {
            log.warn("No PDF from the creation time found for {}, using the saved link", documentNumber);
        }
        return original.orElse(savedUrl);
    }

    static OptionalLong uploadTime(String url) {
        Matcher matcher = UPLOAD_TIME.matcher(url);
        return matcher.find() ? OptionalLong.of(Long.parseLong(matcher.group(1))) : OptionalLong.empty();
    }

    static boolean isUploadedAtCreation(String url, long createdMillis) {
        OptionalLong uploaded = uploadTime(url);
        return uploaded.isPresent()
                && uploaded.getAsLong() >= createdMillis - BEFORE_CREATION.toMillis()
                && uploaded.getAsLong() <= createdMillis + AFTER_CREATION.toMillis();
    }

    static Optional<String> earliestAtCreation(Collection<String> urls, long createdMillis) {
        return urls.stream()
                .filter(url -> isUploadedAtCreation(url, createdMillis))
                .min(Comparator.comparingLong(url -> uploadTime(url).getAsLong()));
    }

    /** Every file uploaded for this document number. */
    private List<String> listUploads(String savedUrl, String documentNumber) {
        // The same naming as the upload: anything but letters and digits becomes "_"
        String prefix = "invoices/invoice_" + documentNumber.replaceAll("[^a-zA-Z0-9]", "_") + "_";
        String resourceType = savedUrl.contains("/raw/upload/") ? "raw" : "image";
        try {
            List<String> urls = new ArrayList<>();
            Object cursor = null;
            do {
                Map<?, ?> page = cloudinary.api().resources(ObjectUtils.asMap(
                        "type", "upload",
                        "resource_type", resourceType,
                        "prefix", prefix,
                        "max_results", 500,
                        "next_cursor", cursor));
                for (Object resource : (List<?>) page.get("resources")) {
                    urls.add(String.valueOf(((Map<?, ?>) resource).get("secure_url")));
                }
                cursor = page.get("next_cursor");
            } while (cursor != null);
            return urls;
        } catch (Exception e) {
            throw new RuntimeException("Could not look up the original PDF of " + documentNumber, e);
        }
    }
}
