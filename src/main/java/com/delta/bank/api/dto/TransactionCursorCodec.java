package com.delta.bank.api.dto;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;

// Adnotacja @Component pozwoli później wstrzyknąć kodek do serwisu.
@Component
/**
 * Koduje i dekoduje kursory stronicowania transakcji jako tokeny Base64 bezpieczne dla adresów URL.
 * Token zawiera wersję, datę i godzinę utworzenia transakcji oraz dodatni identyfikator.
 */
public class TransactionCursorCodec {

    public String encode(TransactionCursor cursor) {
        if (cursor == null
                || cursor.createdAt() == null
                || cursor.id() == null
                || cursor.id() <= 0) {
            throw new IllegalArgumentException("Cursor must contain a timestamp and a positive id");
        }

        // prosty i wersjonowalny format payloadu:: "v1|data|id" to format payloadu przed kodowaniem.
        String payload = "v1|" + cursor.createdAt() + "|" + cursor.id();

        // Użycie getUrlEncoder().withoutPadding() sprawia, że token nadaje się do parametru URL.
        // Adnotacja @Component pozwoli później wstrzyknąć kodek do serwisu.
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    public TransactionCursor decode(String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Cursor token must not be blank");
        }

        final String payload;
        try {
            payload = new String(
                    Base64.getUrlDecoder().decode(token),
                    StandardCharsets.UTF_8
            );
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Cursor token must be valid URL-safe Base64", ex);
        }

        String[] parts = payload.split("\\|", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException("Cursor token has an invalid format");
        }
        if (!"v1".equals(parts[0])) {
            throw new IllegalArgumentException("Cursor token version is not supported");
        }

        final LocalDateTime createdAt;
        try {
            createdAt = LocalDateTime.parse(parts[1]);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("Cursor timestamp is invalid", ex);
        }

        final long id;
        try {
            id = Long.parseLong(parts[2]);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Cursor id must be a positive integer", ex);
        }

        if (id <= 0) {
            throw new IllegalArgumentException("Cursor id must be a positive integer");
        }

        return new TransactionCursor(createdAt, id);
    }
}