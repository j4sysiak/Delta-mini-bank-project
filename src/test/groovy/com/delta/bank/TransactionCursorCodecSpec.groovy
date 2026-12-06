package com.delta.bank

import com.delta.bank.api.dto.TransactionCursor
import com.delta.bank.api.dto.TransactionCursorCodec
import spock.lang.Specification
import spock.lang.Unroll

import java.nio.charset.StandardCharsets
import java.time.LocalDateTime

class TransactionCursorCodecSpec extends Specification {

    private final TransactionCursorCodec codec = new TransactionCursorCodec()
    private static final LocalDateTime CREATED_AT = LocalDateTime.parse("2025-01-01T12:00:00")

    def "koduje i dekoduje kursor bez utraty danych"() {
        given:
        def cursor = new TransactionCursor(CREATED_AT, 42L)

        when:
        def token = codec.encode(cursor)
        def decoded = codec.decode(token)

        then:
        decoded == cursor
    }

    // Sprawdzamy, czy koder tworzy token, który:
    //  - jest URL-safe — zawiera tylko litery, cyfry, _ i -, więc można go użyć w adresie URL;
    //  - nie ma paddingu — nie zawiera znaków = dodawanych czasem na końcu kodowania Base64.
    def "tworzy token URL-safe bez paddingu"() {
        when:
        def token = codec.encode(new TransactionCursor(CREATED_AT, 42L))

        then:
        token ==~ /[A-Za-z0-9_-]+/
        !token.contains("=")
    }

    def "odrzuca niepoprawny Base64"() {
        when:
        codec.decode("not-valid-base64!")

        then:
        thrown(IllegalArgumentException)
    }

    @Unroll
    def "odrzuca payload z nieprawidłowym formatem: #payload"() {
        when:
        codec.decode(encodePayload(payload))

        then:
        thrown(IllegalArgumentException)

        where:
        payload << [
                "v1|2025-01-01T12:00:00",
                "v1|2025-01-01T12:00:00|42|extra",
                "v2|2025-01-01T12:00:00|42"
        ]
    }

    @Unroll
    def "odrzuca nieprawidłowe dane kursora: #payload"() {
        when:
        codec.decode(encodePayload(payload))

        then:
        thrown(IllegalArgumentException)

        where:
        payload << [
                "v1|not-a-date|42",
                "v1|2025-01-01T12:00:00|abc",
                "v1|2025-01-01T12:00:00|0",
                "v1|2025-01-01T12:00:00|-1"
        ]
    }

    private static String encodePayload(String payload) {
        Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8))
    }
}