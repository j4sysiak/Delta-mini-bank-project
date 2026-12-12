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


/**
 * Testy specyfikacji dla {@link TransactionCursorCodec}.
 *
 * Weryfikują kodowanie i dekodowanie kursorów, odrzucanie niepoprawnych
 * lub zmodyfikowanych tokenów oraz obsługę klucza podpisującego i TTL.
 */
class TransactionCursorCodecSpec extends Specification {


    // Jawny klucz testowy, taki sam jak w application-test.yml.
    private static final String TEST_KEY = "MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE="

    // Alternatywny, deterministyczny klucz testowy (32 bajty), różny od TEST_KEY.
    // Przydatny do sprawdzania, że token podpisany innym kluczem zostanie odrzucony.
    private static final String NEXT_TEST_KEY =
            Base64.getEncoder().encodeToString((1..32) as byte[])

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

    // Test sprawdza rotację klucza podpisującego:
    // token utworzony starym kluczem pozostaje ważny tuż przed wygaśnięciem (1 ms przed wygaśnięciem tokenu),
    // ale jest odrzucany dokładnie w chwili wygaśnięcia (12:15:00.000Z) — nawet gdy stary
    // klucz nadal znajduje się na liście kluczy weryfikujących.
    def "po rotacji poprzedni klucz weryfikuje token tylko do wygaśnięcia"() {
        given:
        def cursor = new TransactionCursor(CREATED_AT, 42L)
        def token = codec.encode(cursor) // istniejący kodek podpisuje kluczem A o 12:00Z

        def expiresAt = Instant.parse(EXPIRES_AT)

        // `beforeExpiry` tworzy kodek z nowym aktywnym kluczem (`NEXT_TEST_KEY`) i poprzednim kluczem (`TEST_KEY`).
        // Zegar ustawiono 1 ms przed wygaśnięciem tokenu, by sprawdzić, że token podpisany poprzednim kluczem nadal jest wtedy akceptowany.
        def beforeExpiry = codecWithKey(
                NEXT_TEST_KEY
                ,Clock.fixed(expiresAt.minusMillis(1), ZoneOffset.UTC) // 1 ms przed wygaśnięciem tokenu
                ,TEST_KEY)

        // `atExpiry` tworzy kodek z tym samym nowym aktywnym kluczem i poprzednim kluczem,
        // ale zegar ustawiono dokładnie na czas wygaśnięcia tokenu.
        def atExpiry = codecWithKey(
                NEXT_TEST_KEY
                ,Clock.fixed(expiresAt, ZoneOffset.UTC)  // dokładnie w momencie wygaśnięcia tokenu
                ,TEST_KEY)

        expect:
        beforeExpiry.decode(token) == cursor

        when:
        atExpiry.decode(token)

        then:
        thrown(IllegalArgumentException)
    }

    def "po rotacji nowe tokeny są podpisywane wyłącznie aktywnym kluczem"() {
        given:
        def clock = Clock.fixed(Instant.parse("2026-01-01T12:01:00Z"), ZoneOffset.UTC)
        // rotated to kodek po rotacji:
        // podpisuje nowe tokeny kluczem NEXT_TEST_KEY, a TEST_KEY zachowuje do weryfikacji starszych tokenów.
        def rotated = codecWithKey(NEXT_TEST_KEY, clock, TEST_KEY)

        // Dopiero codecWithKey(NEXT_TEST_KEY, clock) tworzy kodek bez poprzedniego klucza.
        def onlyNewKey = codecWithKey(NEXT_TEST_KEY, clock)

        // Dopiero codecWithKey(TEST_KEY, clock) tworzy kodek bez poprzedniego klucza.
        def onlyOldKey = codecWithKey(TEST_KEY, clock)

        // cursor to obiekt reprezentujący pozycję w historii transakcji, zawierający datę utworzenia i identyfikator transakcji.
        def cursor = new TransactionCursor(CREATED_AT, 42L)

        // token to zakodowany i podpisany `cursor`, który zostanie zweryfikowany przez różne kodeki w teście.
        // Rotacja klucza oznacza, że nowe tokeny są podpisywane wyłącznie aktywnym kluczem NEXT_TEST_KEY,
        // a poprzedni klucz TEST_KEY jest używany tylko do weryfikacji starszych tokenów.
        def token = rotated.encode(cursor)

        expect:
        // Sprawdza, że token podpisany nowym kluczem jest poprawnie dekodowany przez kodek z tym samym nowym kluczem.
        // więc do zweryfikowania tokenu i odzyskania kursora wystarcza nowy klucz.
        onlyNewKey.decode(token) == cursor

        when:
        // stare tokeny podpisane poprzednim kluczem TEST_KEY są odrzucane po rotacji,
        // nawet jeśli poprzedni klucz TEST_KEY nadal jest na liście weryfikujących.
        onlyOldKey.decode(token)

        then:
        thrown(IllegalArgumentException)
    }

    def "po usunięciu poprzedniego klucza świeży token z tym kluczem jest odrzucany"() {
        given:
        // cursor to obiekt reprezentujący pozycję w historii transakcji, zawierający datę utworzenia i identyfikator transakcji.
        def cursor = new TransactionCursor(CREATED_AT, 42L)

        // token to zakodowany i podpisany `cursor`, który zostanie zweryfikowany przez różne kodeki w teście.
        def token = codec.encode(cursor)

        def clock = Clock.fixed(Instant.parse("2026-01-01T12:01:00Z"), ZoneOffset.UTC)

        // onlyNewKey to kodek z nowym kluczem NEXT_TEST_KEY, używany do weryfikacji tokenów podpisanych tym kluczem.
        def onlyNewKey = codecWithKey(NEXT_TEST_KEY, clock)

        when:
        onlyNewKey.decode(token)

        then:
        thrown(IllegalArgumentException)
    }

    @Unroll
    def "konstruktor odrzuca poprzedni klucz: #reason"() {
        given:
        def clock = Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC)

        when:
        codecWithKey(TEST_KEY, clock, previousKey)

        then:
        def error = thrown(IllegalArgumentException)
        error.message.startsWith("Previous cursor signing key")

        where:
        reason                  | previousKey
        "nie jest Base64"       | "not-base64!"
        "ma tylko 31 bajtów"    | Base64.getEncoder().encodeToString(new byte[31])
        "powiela aktywny klucz" | TEST_KEY
        "to same spacje"       | "   "
    }

    private static TransactionCursorCodec codecWithKey(String key) {
        def fixedClock = Clock.fixed(
                Instant.parse("2026-01-01T12:00:00Z"),
                ZoneOffset.UTC
        )
        codecWithKey(key, fixedClock)
    }

    // null to wartość domyślna trzeciego argumentu, używana tylko wtedy, gdy go pominiesz.
    // W codecWithKey(NEXT_TEST_KEY, clock, TEST_KEY) przekazujesz go jawnie, więc previousKey ma wartość TEST_KEY, a nie null.
    private static TransactionCursorCodec codecWithKey(String key, Clock clock, String previousKey = null) {
        def properties = new CursorTokenProperties()
        properties.setSigningKey(key)
        properties.setPreviousSigningKey(previousKey)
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