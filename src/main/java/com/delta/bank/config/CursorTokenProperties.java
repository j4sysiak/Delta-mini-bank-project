package com.delta.bank.config;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Wiąże konfigurację Springa bank.cursor.* z polem signingKey
 * Właściwości konfiguracji tokenów kursora z prefiksem {@code bank.cursor}.
 * Klucz podpisujący jest wymagany i nie może być pusty.
 * */
@Validated  // odrzuca brakujący lub pusty klucz
@ConfigurationProperties(prefix = "bank.cursor")  //  mówi Springowi, że wartości dla tej klasy zaczynają się od bank.cursor
                                                  //  src/main/resources/application.yml
                                                  //   bank:
                                                  //     cursor:
                                                  //       signing-key: moj-klucz  ${BANK_CURSOR_SIGNING_KEY:}
public class CursorTokenProperties {

    @NotNull
    private String signingKey;

    public String getSigningKey() {
        return signingKey;
    }

    public void setSigningKey(String signingKey) {
        this.signingKey = signingKey;
    }
}
