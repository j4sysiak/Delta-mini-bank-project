package com.delta.bank.config;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;
import java.time.Duration;

/**
 * Właściwości konfiguracji tokenów kursora z prefiksem {@code bank.cursor}.
 *
 * <ul>
 *   <li>{@code bank.cursor.signing-key} – wymagany klucz do podpisywania tokenów.</li>
 *   <li>{@code bank.cursor.ttl} – czas ważności tokenu jako {@link Duration},
 *       np. {@code 15m}. Jeśli nie ustawiono wartości, pole pozostaje {@code null}.</li>
 * </ul>
 */
@Validated  // odrzuca brakujący lub pusty klucz
@ConfigurationProperties(prefix = "bank.cursor")  // mówi Springowi, że wartości dla tej klasy zaczynają się od bank.cursor
                                                  // czyli, czyta properitasy: `src/main/resources/application.yml`
                                                  //
                                                  //    bank:
                                                  //      cursor:
                                                  //        signing-key: moj-klucz  ${BANK_CURSOR_SIGNING_KEY:}
public class CursorTokenProperties {

    @NotNull
    private String signingKey;

    private Duration ttl;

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
