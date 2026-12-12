package com.delta.bank.config;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
import java.time.Duration;

/**
 * Właściwości konfiguracji tokenów kursora z prefiksem {@code bank.cursor}.
 *
 * <ul>
 *   <li>{@code bank.cursor.signing-key} – wymagany, aktualny klucz do podpisywania tokenów.</li>
 *   <li>{@code bank.cursor.previous-signing-key} – opcjonalny poprzedni klucz,
 *       używany wyłącznie do weryfikacji tokenów podpisanych przed rotacją.
 *       Jeśli nie ustawiono wartości, pole pozostaje {@code null}.</li>
 *   <li>{@code bank.cursor.ttl} – czas ważności tokenu jako {@link Duration},
 *       np. {@code 15m}. Jeśli nie ustawiono wartości, pole pozostaje {@code null}.</li>
 * </ul>
 */
@Validated  // odrzuca brakujący lub pusty klucz
// mówi Springowi, że wartości dla tej klasy zaczynają się od bank.cursor
// czyli, czyta properitasy: `src/main/resources/application.yml`
//
//    bank:
//      cursor:
//        signing-key: moj-klucz  ${BANK_CURSOR_SIGNING_KEY:}
@ConfigurationProperties(prefix = "bank.cursor")
public class CursorTokenProperties {

    @NotNull
    private String signingKey;

    private Duration ttl;

    private String previousSigningKey;

    public String getPreviousSigningKey() {
        return previousSigningKey;
    }

    public void setPreviousSigningKey(String previousSigningKey) {
        this.previousSigningKey = previousSigningKey;
    }

    public Duration getTtl() {
        return ttl;
    }

    public void setTtl(Duration ttl) {
        this.ttl = ttl;
    }

    public String getSigningKey() {
        return signingKey;
    }

    public void setSigningKey(String signingKey) {
        this.signingKey = signingKey;
    }
}
