package com.delta.bank

import com.delta.bank.api.dto.TransactionCursorCodec
import groovy.json.JsonSlurper
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import spock.lang.Unroll

import java.nio.charset.StandardCharsets
import java.sql.Timestamp
import java.time.LocalDateTime

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

import com.delta.bank.api.dto.TransactionCursor
import com.delta.bank.config.CursorTokenProperties
import java.time.Clock

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath


@AutoConfigureMockMvc
class TransactionHistoryCursorSpec extends BaseIntegrationSpec {

    private static final String ACCOUNT = "PLN-6201"
    private static final String OTHER_ACCOUNT = "PLN-6202"
    private static final String SAME_TIME = "2025-01-01T12:00:00"

    @Autowired
    MockMvc mockMvc

    @Autowired
    TransactionCursorCodec codec

    @Autowired
    CursorTokenProperties cursorProperties

    @Autowired
    Clock clock

    def setup() {
        insertTransaction(ACCOUNT, "tie-a", SAME_TIME)
        insertTransaction(ACCOUNT, "tie-b", SAME_TIME)
        insertTransaction(ACCOUNT, "tie-c", SAME_TIME)
        insertTransaction(ACCOUNT, "older-a", "2025-01-01T11:00:00")
        insertTransaction(ACCOUNT, "older-b", "2025-01-01T10:00:00")
        insertTransaction(OTHER_ACCOUNT, "other-account-older", "2025-01-01T11:30:00")

        // Rekord transakcji dla `OTHER_ACCOUNT` ma ten sam `created_at`, co trzy wpisy `ACCOUNT`,
        // ale zostanie odfiltrowany przez warunek konta w zapytaniu.
        // Nie wpływa on na kursory ani kolejność wyników.
        // co się z nim stanie? Zostanie po prostu zignorowany w wynikach dla ACCOUNT
        // dlaczego ? Ponieważ w zapytaniu do bazy danych, które pobiera transakcje dla danego konta,
        // jest warunek `WHERE account_number = :account`.
        // W związku z tym transakcja dla OTHER_ACCOUNT nie spełnia tego warunku i nie zostanie uwzględniona w wynikach dla ACCOUNT.
        insertTransaction(OTHER_ACCOUNT, "other-account", SAME_TIME)
    }

    private void insertTransaction(String account, String description, String date) {
        Timestamp timestamp = Timestamp.valueOf(LocalDateTime.parse(date))

        jdbcTemplate.update(
                """insert into bank_transactions
                   (account_number, type, amount, currency, description,
                    status, created_at, updated_at)
                   values (?, ?, ?, ?, ?, ?, ?, ?)""",
                account,
                "DEPOSIT",
                new BigDecimal("10.00"),
                "PLN",
                description,
                "POSTED",
                timestamp,
                timestamp
        )
    }

    private Map fetchPage(String account, Map<String, String> parameters) {

        // Tworzymy obiekt żądania GET i dodajemy do niego opcjonalne parametry paginacji i kursora.
        def request = get("/accounts/${account}/transactions/cursor")

        // a gdzie dodajemy te parametry?
        // Dodajemy je do obiektu `request` właśnie tu, za pomocą metody `param`, która dodaje parametry zapytania do żądania HTTP.
        // Ta linia przechodzi po wszystkich parach **name-value** w mapie `parameters`
        // i dopisuje je do żądania HTTP jako parametry query.
        //
        //Na przykład dla `[size: "2", cursorId: "15"]` doda do żądania `?size=2&cursorId=15`.
        // `request` jest tu obiektem budującym żądanie GET, które później wykona `mockMvc.perform(request)`.
        // closure wykona się tu dwa razy:
        //  - najpierw z name = "size", value = "2"
        //  - potem z name = "cursorId", value = "15".
        //  W każdej iteracji dodaje tę parę jako parametr do żądania.
        // Klamrowy zapis { ... } to w Groovy typowa składnia closure; name i value to jej argumenty.
        parameters.each { name, value -> request.param(name, value) }   // przykładowy wynik endpointu: `?size=2&cursorId=15`

        // jako odpowiedź spodziewamy się JSON-a, który parsujemy potem i zwracamy jako Mapę
        def response = mockMvc.perform(request)
                .andExpect(status().isOk())
                .andReturn()
                .response

        // response parsujemy i zwracamy jako Map
        new JsonSlurper().parseText(response.contentAsString) as Map
    }

    def "przechodzi przez wszystkie strony bez pominięć i duplikatów"() {

        when:
        def first = fetchPage(ACCOUNT, [size: "2"])
        def second = fetchPage(ACCOUNT, [size: "2", cursor: first.nextCursor])
        def third = fetchPage(ACCOUNT, [size: "2", cursor: second.nextCursor])

        then:
        // Ta asercja sprawdza, czy opisy transakcji na pierwszej stronie mają dokładnie tę kolejność: tie-c, potem tie-b.
        // W Groovy zapis first.content *.description pobiera właściwość description z każdego elementu listy content (operator spread-dot *.).
        // Operator == porównuje otrzymaną listę z oczekiwaną.
        first.content*.description == ["tie-c", "tie-b"]

        first.hasNext
        first.nextCursor instanceof String
        codec.decode(first.nextCursor).id() == first.content[-1].id
        codec.decode(first.nextCursor).createdAt() == LocalDateTime.parse(first.content[-1].createdAt)

        second.content*.description == ["tie-a", "older-a"]
        second.hasNext
        codec.decode(second.nextCursor).id() == second.content[-1].id

        third.content*.description == ["older-b"]
        !third.hasNext
        third.nextCursor == null

        def allContent = first.content + second.content + third.content
        allContent*.description == ["tie-c", "tie-b", "tie-a", "older-a", "older-b"]
        allContent*.id.toSet().size() == 5
        allContent.every { it.accountNumber == ACCOUNT }
    }

    def "puste konto zwraca pustą stronę bez kursora"() {
        when:
        def result = fetchPage("PLN-EMPTY", [size: "2"])

        then:
        result.content == []
        !result.hasNext
        result.nextCursor == null
    }

    @Unroll
    def "odrzuca niepoprawne parametry kursora: #parameters"() {
        when:
        def request = get("/accounts/${ACCOUNT}/transactions/cursor")
        parameters.each { name, value -> request.param(name, value) }

        def response = mockMvc.perform(request)
                .andExpect(status().isBadRequest())
                .andReturn()
                .response

        def body = new JsonSlurper().parseText(response.contentAsString) as Map

        then:
        body.status == 400
        body.errorCode == "INVALID_REQUEST"
        body.message

        where:
        parameters << [
                [size: "0"],
                [size: "101"],
                [size: "abc"],
                [cursor: "not-valid-base64!"],
                [cursor: encodePayload("v2|2025-01-01T12:00:00|42")],
                [cursor: encodePayload("v1|not-a-date|42")],
                [cursor: encodePayload("v1|2025-01-01T12:00:00|0")]
        ]
    }

    def "kursor jednego konta nie ujawnia transakcji innego konta"() {
        given:
        def firstPage = fetchPage(ACCOUNT, [size: "2"])

        when:
        def otherAccountPage = fetchPage(
                OTHER_ACCOUNT,
                [size: "2", cursor: firstPage.nextCursor]
        )

        then:
        otherAccountPage.content*.accountNumber == [OTHER_ACCOUNT]
        otherAccountPage.content*.description == ["other-account-older"]
    }

    def "wygasły kursor zwraca HTTP 400 i INVALID_REQUEST"() {
        given:
        def pastClock = Clock.offset(
                clock, cursorProperties.getTtl().plusSeconds(1).negated())  // ttl: 15m + 1 s

        // Używamy tego samego klucza, ale cofamy zegar o TTL + 1 sekundę,
        // żeby token miał poprawny podpis, lecz był już wygasły podczas walidacji.
        def issuer = new TransactionCursorCodec(cursorProperties, pastClock)

        def cursor = new TransactionCursor(LocalDateTime.parse(SAME_TIME), 42L)  // "2025-01-01T12:00:00"
        def expiredToken = issuer.encode(cursor)

        expect:
        mockMvc.perform(get("/accounts/${ACCOUNT}/transactions/cursor")
                .param("size", "2")
                .param("cursor", expiredToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.status').value(400))
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))
    }

    private static String encodePayload(String payload) {
        Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8))
    }
}