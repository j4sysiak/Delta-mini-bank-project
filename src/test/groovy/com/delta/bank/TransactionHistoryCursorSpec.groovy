package com.delta.bank

import groovy.json.JsonSlurper
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import spock.lang.Unroll

import java.sql.Timestamp
import java.time.LocalDateTime

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@AutoConfigureMockMvc
class TransactionHistoryCursorSpec extends BaseIntegrationSpec {

    private static final String ACCOUNT = "PLN-6201"
    private static final String OTHER_ACCOUNT = "PLN-6202"
    private static final String SAME_TIME = "2025-01-01T12:00:00"

    @Autowired
    MockMvc mockMvc

    def setup() {
        insertTransaction(ACCOUNT, "tie-a", SAME_TIME)
        insertTransaction(ACCOUNT, "tie-b", SAME_TIME)
        insertTransaction(ACCOUNT, "tie-c", SAME_TIME)
        insertTransaction(ACCOUNT, "older-a", "2025-01-01T11:00:00")
        insertTransaction(ACCOUNT, "older-b", "2025-01-01T10:00:00")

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
        def first = fetchPage(ACCOUNT, [size: "2"])  // parametr endpointu: `?size=2`

        // `first.content[-1]` pobiera  ostatni element listy `content`  w Groovy — tutaj ostatnią transakcję z pierwszej strony.
        // Ponieważ strona ma rozmiar `2`, będzie to `tie-b`.
        // Dalej test porównuje z nią kursor, by sprawdzić, czy wskazuje właśnie ostatni rekord strony.
        def firstLast = first.content[-1]

        // firstCursor przyjmuje obiekt nextCursor z JSON-a pierwszej strony.
        // Zatem firstCursor to kursor wskazujący ostatni rekord pierwszej strony (tie-b) i powinien mieć:
        //  - firstCursor.createdAt — datę ostatniej transakcji,
        //  - firstCursor.id — ID ostatniej transakcji.
        //
        // Ten kursor jest później używany do pobrania drugiej strony: [cursorCreatedAt: ..., cursorId: ...].
        // Dzięki niemu druga strona zaczyna się od następnych pasujących rekordów zamiast od początku.
        def firstCursor = first.nextCursor // first.nextCursor pochodzi z JSON-a i jest mapą (Map), zawierającą m.in. pola createdAt i id. W tym teście kursor powinien być niepusty..

        // Przykładowo, jeśli transakcja `tie-b` ma ID 42, to żądanie zbudowane w tym fragmencie będzie wyglądało tak:
        // GET /accounts/PLN-6201/transactions/cursor?size=2&cursorCreatedAt=2025-01-01T12:00:00&cursorId=42
        // cursorCreatedAt i cursorId pochodzą z firstCursor, czyli wskazują ostatnią transakcję pierwszej strony.
        // Rzeczywiste ID zależy od danych w bazie.
        def second = fetchPage(ACCOUNT, [
                size           : "2",
                cursorCreatedAt: firstCursor.createdAt.toString(),
                cursorId       : firstCursor.id.toString()
        ])
        // i tu się powtarza: pobieramy ostatni rekord drugiej strony i jego kursor, by pobrać trzecią stronę.
        def secondLast = second.content[-1]
        // i tu się też powtarza: pobieramy kursor z drugiej strony, by pobrać trzecią stronę.
        def secondCursor = second.nextCursor

        // a tu pobieramy trzecią stronę, używając kursora z drugiej strony.
        // W tym przypadku powinniśmy dostać tylko jedną transakcję: "older-b".
        def third = fetchPage(ACCOUNT, [
                size           : "2",
                cursorCreatedAt: secondCursor.createdAt.toString(),
                cursorId       : secondCursor.id.toString()
        ])

        then:
        // Ta asercja sprawdza, czy opisy transakcji na pierwszej stronie mają dokładnie tę kolejność: tie-c, potem tie-b.
        // W Groovy zapis first.content *.description pobiera właściwość description z każdego elementu listy content (operator spread-dot *.).
        // Operator == porównuje otrzymaną listę z oczekiwaną.
        first.content*.description == ["tie-c", "tie-b"]

        first.hasNext
        firstCursor.createdAt == firstLast.createdAt
        firstCursor.id.toString() == firstLast.id.toString()

        second.content*.description == ["tie-a", "older-a"]
        second.hasNext
        secondCursor.createdAt == secondLast.createdAt
        secondCursor.id.toString() == secondLast.id.toString()

        third.content*.description == ["older-b"]
        !third.hasNext
        third.nextCursor == null

        def allContent = first.content + second.content + third.content
        allContent*.description == ["tie-c", "tie-b", "tie-a", "older-a", "older-b"]
        allContent*.id.toSet().size() == 5
        allContent.every { it.accountNumber == ACCOUNT }  // Closure typu predicate sprawdzający,
                                                          // czy wszystkie transakcje mają numer konta równy ACCOUNT.
                                                          // Zwraca true, jeśli wszystkie spełniają warunek.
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
        body.errorCode == "INVALID_REQUEST"

        where:
        parameters << [
                [size: "0"],
                [size: "101"],
                [cursorCreatedAt: SAME_TIME],
                [cursorId: "1"],
                [cursorCreatedAt: "not-a-date", cursorId: "1"],
                [cursorCreatedAt: SAME_TIME, cursorId: "abc"],
                [cursorCreatedAt: SAME_TIME, cursorId: "0"],
                [cursorCreatedAt: SAME_TIME, cursorId: "-1"]
        ]
    }
}