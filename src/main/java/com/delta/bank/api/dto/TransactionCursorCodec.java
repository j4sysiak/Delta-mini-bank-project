package com.delta.bank.api.dto;

import com.delta.bank.config.CursorTokenProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.time.Duration;
import java.time.Instant;


/**
 * Koduje i dekoduje kursory stronicowania transakcji jako tokeny Base64 bezpieczne dla adresów URL.
 * Token zawiera wersję, datę i godzinę utworzenia transakcji oraz dodatni identyfikator.
 */
@Component // Ta adnotacja @Component pozwoli później wstrzyknąć kodek do serwisu.
public class TransactionCursorCodec {

    private static final String ALGORITHM = "HmacSHA256";

    // padding to jest znak '=' na końcu Base64, który jest opcjonalny i nie jest emitowany w naszym formacie.
    // służy do wyrównania długości Base64 do wielokrotności 4 bajtów, ale nie jest potrzebny w naszym formacie.

    // Emitujemy Base64 URL-safe bez paddingu; decodeTokenPart() odrzuca inne zapisy.
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

    // Dekoduje Base64 URL-safe; zapis bez paddingu wymusza decodeTokenPart().
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

    // Klucz podpisujący HMAC-SHA256, który jest wstrzykiwany przez konstruktor z konfiguracji Springa.
    // służy do podpisywania i weryfikacji tokenów kursora, aby wykryć ich zmianę.
    private final SecretKeySpec signingKey;

    private final Duration ttl;

    private final Clock clock;

    public TransactionCursorCodec(CursorTokenProperties properties, Clock clock) {
        this.clock = clock;
        Duration configuredTtl = properties.getTtl();
        if (configuredTtl == null
                || configuredTtl.isZero()
                || configuredTtl.isNegative()) {
            throw new IllegalArgumentException("Cursor TTL must be positive");
        }
        this.ttl = configuredTtl;

        String configuredKey = properties.getSigningKey();
        if (configuredKey == null || configuredKey.isBlank()) {
            throw new IllegalArgumentException("Cursor signing key is required");
        }

        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(configuredKey);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Cursor signing key must be valid Base64");
        }

        if (keyBytes.length < 32) {
            throw new IllegalArgumentException(
                    "Cursor signing key must contain at least 32 bytes");
        }

        // Ta linia tworzy obiekt klucza kryptograficznego z wcześniej sprawdzonych bajtów `keyBytes`, przeznaczony do algorytmu `HmacSHA256`.
        // Obiekt jest zapisany w polu `signingKey`, by później użyć go do podpisywania i weryfikacji tokenów.
        this.signingKey = new SecretKeySpec(keyBytes, ALGORITHM);
    }

    public String encode(TransactionCursor cursor) {
        if (cursor == null
                || cursor.createdAt() == null
                || cursor.id() == null
                || cursor.id() <= 0) {
            throw new IllegalArgumentException("Cursor must contain a timestamp and a positive id");
        }

        // prosty i wersjonowalny format payloadu:: "v1|data|id" to format payloadu przed kodowaniem.
        //String payload = "v1|" + cursor.createdAt() + "|" + cursor.id();
        Instant expiresAt = clock.instant().plus(ttl);
        String payload = "v2|" + cursor.createdAt() + "|" + cursor.id() + "|" + expiresAt;

        // koduje treść kursora (v1|data|id) do Base64 URL-safe bez paddingu.
        String encodedPayload = URL_ENCODER.encodeToString(payload.getBytes(StandardCharsets.UTF_8));

        // oblicza HMAC-SHA256 z zakodowanej treści, a potem koduje podpis w tym samym formacie.
        String encodedSignature = URL_ENCODER.encodeToString(sign(encodedPayload));

        // Później obie części są łączone kropką: `zakodowana_treść.podpis`.
        // Podpis pozwala wykryć zmianę tokenu, ale nie ukrywa jego zawartości — Base64 to kodowanie, nie szyfrowanie.
        return encodedPayload + "." + encodedSignature;
    }

    public TransactionCursor decode(String token) {
        if (token == null || token.isBlank()) {
            throw invalidToken();
        }

        String[] parts = token.split("\\.", -1);
        if (parts.length != 2) {
            throw invalidToken();
        }

        byte[] payloadBytes = decodeTokenPart(parts[0]);
        byte[] signature = decodeTokenPart(parts[1]);

/*
        Weryfikacja podpisu HMAC przy dekodowaniu tokenu kursora:
         1. `sign(parts[0])` — ponownie liczy HMAC-SHA256 z zakodowanej części payloadu (tej przed kropką).
         2. `MessageDigest.isEqual(...)` — porównuje obliczony podpis z podpisem przesłanym w tokenie (`signature`), w sposób odporny na ataki czasowe (constant-time comparison), żeby atakujący nie mógł zgadywać podpisu bajt po bajcie na podstawie czasu odpowiedzi.
         3. Jeśli podpisy się nie zgadzają (ktoś zmienił payload lub token jest sfałszowany), rzucany jest wyjątek `invalidToken()` (`IllegalArgumentException: "Invalid cursor token"`).
       To poprawny, standardowy sposób weryfikacji integralności podpisanego tokenu przed jego dalszym parsowaniem w `parsePayload`.*/
        if (!MessageDigest.isEqual(sign(parts[0]), signature)) {
            throw invalidToken();
        }

        return parsePayload(new String(payloadBytes, StandardCharsets.UTF_8));
    }

    //  Liczy HMAC z zakodowanej części przed kropką, tak samo przy tworzeniu i weryfikacji tokenu.
    //  Dla każdego obliczenia tworzy osobny Mac, bo Spring współdzieli kodek między żądaniami.
    //  HMAC wykrywa zmianę danych, ale ich nie szyfruje.
    private byte[] sign(String encodedPayload) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(signingKey);
            return mac.doFinal(encodedPayload.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot compute cursor HMAC", ex);
        }
    }

    private static byte[] decodeTokenPart(String part) {
        if (part.isEmpty()) {
            throw invalidToken();
        }

        byte[] decoded;
        try {
            decoded = URL_DECODER.decode(part);
        } catch (IllegalArgumentException ex) {
            throw invalidToken();
        }

        // Akceptujemy tylko zapis Base64 URL-safe bez paddingu, który sami emitujemy.
        if (!URL_ENCODER.encodeToString(decoded).equals(part)) {
            throw invalidToken();
        }
        return decoded;
    }

    private TransactionCursor parsePayload(String payload) {
        String[] fields = payload.split("\\|", -1);
        if (fields.length != 4 || !"v2".equals(fields[0])) {
            throw invalidToken();
        }

        LocalDateTime createdAt;
        long id;
        Instant expiresAt;
        try {
            createdAt = LocalDateTime.parse(fields[1]);
            id = Long.parseLong(fields[2]);
            expiresAt = Instant.parse(fields[3]);
        } catch (DateTimeParseException | NumberFormatException ex) {
            throw invalidToken();
        }

        if (id <= 0 || !clock.instant().isBefore(expiresAt)) {
            throw invalidToken();
        }

        return new TransactionCursor(createdAt, id);
    }

    private static IllegalArgumentException invalidToken() {
        return new IllegalArgumentException("Invalid cursor token");
    }
}