package com.delta.bank

import com.delta.bank.api.dto.TransactionCursor
import com.delta.bank.api.dto.TransactionCursorCodec
import com.delta.bank.config.CursorTokenProperties
import spock.lang.Specification
import spock.lang.Unroll

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset


class TransactionCursorCodecSpec extends Specification {


    // Jawny klucz testowy, taki sam jak w application-test.yml.
    private static final String TEST_KEY = "MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE="
    private static final String EXPIRES_AT = "2026-01-01T12:15:00Z"
    private static final String PAYLOAD = "v2|2025-01-01T12:00:00|42|" + EXPIRES_AT
    private static final LocalDateTime CREATED_AT = LocalDateTime.parse("2025-01-01T12:00:00")

    private final TransactionCursorCodec codec = codecWithKey(TEST_KEY)

    def "koduje i dekoduje podpisany `cursor` bez utraty danych"() {
        given:
        // Ta linia tworzy kursor transakcji z datą CREATED_AT i identyfikatorem 42L.
        // Test używa go jako danych wejściowych do `codec.encode(cursor)`,
        // a potem sprawdza, czy po dekodowaniu otrzymuje ten sam kursor. 42L oznacza liczbę typu Long.
        def cursor = new TransactionCursor(CREATED_AT, 42L)

        when:
        // token to taka zakładka do następnej strony transakcji, zakodowana w formacie Base64 z podpisem HMAC-SHA256.
        // API zwraca klientowi token z datą i ID ostatniej transakcji na stronie.
        // Klient odsyła go przy kolejnym żądaniu, a serwer wie, od którego miejsca kontynuować
        // — nawet jeśli kilka transakcji ma tę samą datę.
        // Podpis pozwala serwerowi wykryć, że ktoś zmienił datę lub ID w tokenie.
        // Tutaj codec.encode(cursor) tworzy token na potrzeby testu,
        // a codec.decode(token) == cursor sprawdza, czy można odzyskać ten sam kursor
        def token = codec.encode(cursor)

        then:
        token ==~ /[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+/
        codec.decode(token) == cursor  // sprawdza, czy można odzyskać ten sam kursor
    }

    @Unroll
    def "odrzuca token ze zmienioną częścią: #part"() {
        given:
        def cursor = new TransactionCursor(CREATED_AT, 42L)
        def original = codec.encode(cursor)
        def parts = original.split("\\.", -1)
        def signature = parts[1]
        def changedPayload = base64Url(
                ("v2|" + CREATED_AT + "|43|" + EXPIRES_AT).getBytes(StandardCharsets.UTF_8))

        def replacement = signature.startsWith("A") ? "B" : "A"
        def changedSignature = replacement + signature.substring(1)

        def changedToken = part == "payload"
                ? changedPayload + "." + signature
                : parts[0] + "." + changedSignature

        when:
        codec.decode(changedToken)

        then:
        thrown(IllegalArgumentException)

        where:
        part << ["payload", "podpis"]
    }

    def "odrzuca token podpisany innym kluczem"() {
        given:
        def otherKey = Base64.getEncoder().encodeToString((1..32) as byte[])
        def otherCodec = codecWithKey(otherKey)

        def cursor = new TransactionCursor(CREATED_AT, 42L)
        def token = otherCodec.encode(cursor)

        when:
        codec.decode(token)

        then:
        thrown(IllegalArgumentException)
    }


    @Unroll
    def "odrzuca niepoprawny format tokenu: #token"() {
        when:
        codec.decode(token)

        then:
        thrown(IllegalArgumentException)

        where:
        token << ["", "abc", "abc.def.ghi", "!.AA", "AA.!", "AA."]
    }

    @Unroll
    def "odrzuca błędne dane mimo poprawnego podpisu: #payload"() {
        when:
        codec.decode(signPayload(payload))

        then:
        thrown(IllegalArgumentException)

        where:
        payload << [
                "v2|2025-01-01T12:00:00|42",
                PAYLOAD + "|extra",
                "v1|2025-01-01T12:00:00|42",
                "v2|not-a-date|42|" + EXPIRES_AT,
                "v2|2025-01-01T12:00:00|abc|" + EXPIRES_AT,
                "v2|2025-01-01T12:00:00|0|" + EXPIRES_AT,
                "v2|2025-01-01T12:00:00|-1|" + EXPIRES_AT,
                "v2|2025-01-01T12:00:00|42|not-an-instant"
        ]
    }

    @Unroll
    def "konstruktor odrzuca klucz: #reason"() {
        when:
        codecWithKey(key)

        then:
        thrown(IllegalArgumentException)

        where:
        reason             | key
        "pusty"            | ""
        "nie jest Base64"  | "not-base64!"
        "ma tylko 31 bajtów" | Base64.getEncoder().encodeToString(new byte[31])
    }

    def "`cursor` jest ważny 1 ms przed wygaśnięciem"() {
        given:
        def cursor = new TransactionCursor(CREATED_AT, 42L)
        def token = codec.encode(cursor)
        def reader = codecWithKey(TEST_KEY, Clock.fixed(
                Instant.parse("2026-01-01T12:14:59.999Z"), ZoneOffset.UTC))

        expect:
        reader.decode(token) == cursor  // sprawdza, czy można odzyskać ten sam kursor
    }

    @Unroll
    def "`cursor` jest odrzucany przy odczycie o #readAt"() {
        given:
        def cursor = new TransactionCursor(CREATED_AT, 42L)
        def token = codec.encode(cursor)
        def reader = codecWithKey(TEST_KEY, Clock.fixed(
                Instant.parse(readAt), ZoneOffset.UTC))

        when:
        reader.decode(token)

        then:
        thrown(IllegalArgumentException)

        where:
        // istniejący codec wystawia token o 12:00:00Z `CREATED_AT` z TTL 15m. reader ma ten sam klucz, ale zegar ustawiony na chwilę odczytu.
        // Nie wystawia nowego tokenu, dzięki czemu nie przesuwa terminu ważności.
        readAt << ["2026-01-01T12:15:00Z", "2026-01-01T12:15:00.001Z"]  // równy lub po wygaśnięciu (1 ms po 12:15:00.000Z)
    }

    @Unroll
    def "konstruktor odrzuca TTL: #ttl"() {
        given:
        def properties = new CursorTokenProperties()
        properties.setSigningKey(TEST_KEY)
        properties.setTtl(ttl)
        def fixedClock = Clock.fixed(
                Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC)

        when:
        new TransactionCursorCodec(properties, fixedClock)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == "Cursor TTL must be positive"

        where:
        ttl << [null, Duration.ZERO, Duration.ofSeconds(-1)]
    }

    private static TransactionCursorCodec codecWithKey(String key) {
        def fixedClock = Clock.fixed(
                Instant.parse("2026-01-01T12:00:00Z"),
                ZoneOffset.UTC
        )
        codecWithKey(key, fixedClock)
    }

    private static TransactionCursorCodec codecWithKey(String key, Clock clock) {
        def properties = new CursorTokenProperties()
        properties.setSigningKey(key)
        properties.setTtl(Duration.ofMinutes(15))
        new TransactionCursorCodec(properties, clock)
    }

    private static String signPayload(String payload) {
        def encoded = base64Url(payload.getBytes(StandardCharsets.UTF_8))
        def mac = Mac.getInstance("HmacSHA256")
        mac.init(new SecretKeySpec(
                Base64.getDecoder().decode(TEST_KEY), "HmacSHA256"))
        encoded + "." + base64Url(mac.doFinal(encoded.getBytes(StandardCharsets.US_ASCII)))
    }

    private static String base64Url(byte[] bytes) {
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}