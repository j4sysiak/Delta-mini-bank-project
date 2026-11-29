# Lab 55 — Spring Boot: bezpieczne parsowanie filtrów historii

## Dlaczego ten temat?

W Labie 54 obsłużyłeś błędy konwersji parametrów takich jak `page=abc`.
Parametry `from`, `to`, `minAmount` i `maxAmount` przechodzą jednak przez
kontroler jako `String` i dopiero `TransactionHistoryService` zamienia je
na `LocalDateTime` i `BigDecimal`.

Niepoprawna data powoduje `DateTimeParseException`, a niepoprawna kwota
`NumberFormatException`. Pierwszy z tych wyjątków nie jest podtypem
`IllegalArgumentException`, więc istniejący handler tej klasy go nie obsługuje.
Z kolei komunikat wyjątku parsowania kwoty może zawierać dane od klienta.

W tym labie ujednolicisz obsługę obu przypadków **w serwisie**, a także
sprawdzisz zakres dat w podsumowaniu. Potem przetestujesz prawdziwy serwis
razem z kontrolerem i `GlobalExceptionHandler`, zastępując tylko repozytorium
mockiem Spocka.

**Wymagania:** wykonane Laby 52–54. Nie zmieniaj wersji Java 21,
Spring Boot, Groovy, Spocka ani zależności.

## 1. Ustal kontrakt

Dla `GET /accounts/{number}/transactions`:

- brak filtra oznacza `null` i nie ogranicza wyników;
- `from` i `to` są datami w formacie `LocalDateTime`, np.
  `2025-01-15T10:30:00`, bez strefy czasowej;
- `minAmount` i `maxAmount` są liczbami obsługiwanymi przez `BigDecimal`,
  np. `100.50`;
- każda granica działa także samodzielnie, a dwie równe granice są poprawne;
- odwrócone zakresy dat lub kwot są odrzucane.

Dla `GET /accounts/{number}/summary` obowiązują takie same zasady
parsowania i kolejności `from` oraz `to`. Jednostronne zakresy nadal działają
jak dotychczas.

Błędna wartość daty lub kwoty ma dawać HTTP 400, kod `INVALID_REQUEST`
i komunikat bez podawania surowej wartości, np.:

```json
{
  "status": 400,
  "reason": "Bad Request",
  "errorCode": "INVALID_REQUEST",
  "message": "Parameter 'from' must be a valid ISO local date-time"
}
```

W tym labie nie zmieniasz zasad dotyczących znaku ani skali kwot.
To filtry, a nie kwoty operacji bankowych. Pusty tekst przekazany bezpośrednio
do serwisu jest niepoprawny; brak parametru to `null`.

## 2. Dodaj pomocnicze metody do serwisu

W pliku:
`src\main\java\com\delta\bank\application\service\TransactionHistoryService.java`
dodaj import:

```java
import java.time.format.DateTimeParseException;
```

Wewnątrz klasy dodaj trzy prywatne metody:

```java
private static LocalDateTime parseDateTime(String value, String parameterName) {
    if (value == null) {
        return null;
    }

    try {
        return LocalDateTime.parse(value);
    } catch (DateTimeParseException ex) {
        throw new IllegalArgumentException(
                "Parameter '" + parameterName + "' must be a valid ISO local date-time",
                ex);
    }
}

private static BigDecimal parseAmount(String value, String parameterName) {
    if (value == null) {
        return null;
    }

    try {
        return new BigDecimal(value);
    } catch (NumberFormatException ex) {
        throw new IllegalArgumentException(
                "Parameter '" + parameterName + "' must be a valid decimal number",
                ex);
    }
}

private static void validateDateRange(LocalDateTime from, LocalDateTime to) {
    if (from != null && to != null && from.isAfter(to)) {
        throw new IllegalArgumentException("'from' must not be after 'to'");
    }
}
```

Przechwytujemy tylko wyjątki spodziewane przy parsowaniu i zachowujemy
oryginalny wyjątek jako `cause`. Istniejący handler `IllegalArgumentException`
zwróci komunikat z nowego wyjątku jako HTTP 400; nie dodawaj ogólnego
handlera `Exception`.

## 3. Zastosuj metody w obu operacjach

W `getTransactions(...)` zastąp cztery linie parsowania oraz istniejącą
walidację zakresu dat przez:

```java
LocalDateTime fromDate = parseDateTime(from, "from");
LocalDateTime toDate = parseDateTime(to, "to");
BigDecimal min = parseAmount(minAmount, "minAmount");
BigDecimal max = parseAmount(maxAmount, "maxAmount");

validateDateRange(fromDate, toDate);
```

Zachowaj istniejącą walidację `min > max`, budowanie
`AccountTransactionSpecifications.forHistory(...)` oraz wywołanie
repozytorium. Nie zmieniaj sygnatury serwisu ani filtrów z Laba 52.

W `getSummary(...)` zastąp dwie linie parsowania przez:

```java
LocalDateTime fromDate = parseDateTime(from, "from");
LocalDateTime toDate = parseDateTime(to, "to");
validateDateRange(fromDate, toDate);
```

Pozostałą logikę podsumowania pozostaw bez zmian. Walidacja odwróconego
zakresu w podsumowaniu jest **celową zmianą zachowania**: zamiast wysyłać
takie granice do repozytorium, serwis odrzuca żądanie.

## 4. Przetestuj kontroler i rzeczywisty serwis

Utwórz:
`src\test\groovy\com\delta\bank\api\controller\TransactionHistoryFilterValidationSpec.groovy`

```groovy
package com.delta.bank.api.controller

import com.delta.bank.application.service.TransactionHistoryService
import com.delta.bank.domain.AccountTransactionRepository
import org.spockframework.spring.SpringBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.domain.Specification
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.web.servlet.MockMvc
import spock.lang.Unroll

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(controllers = TransactionController)
@ContextConfiguration(classes = [
        TransactionController, GlobalExceptionHandler, TransactionHistoryService
])
class TransactionHistoryFilterValidationSpec extends spock.lang.Specification {

    @Autowired
    MockMvc mockMvc

    @SpringBean
    AccountTransactionRepository repository = Mock()

    @Unroll
    def "rejects invalid #parameter on #endpoint before querying repository"() {
        when:
        def response = mockMvc.perform(
                get("/accounts/PLN-1/${endpoint}").param(parameter, value))

        then:
        0 * repository._
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.status').value(400))
                .andExpect(jsonPath('$.reason').value("Bad Request"))
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))
                .andExpect(jsonPath('$.message').value(message))

        where:
        endpoint       | parameter   | value        | message
        "transactions" | "from"      | "bad-date"   | "Parameter 'from' must be a valid ISO local date-time"
        "transactions" | "to"        | "2025-02-30T10:00:00" | "Parameter 'to' must be a valid ISO local date-time"
        "transactions" | "minAmount" | "secret-123" | "Parameter 'minAmount' must be a valid decimal number"
        "transactions" | "maxAmount" | "1,50"       | "Parameter 'maxAmount' must be a valid decimal number"
        "summary"      | "from"      | "bad-date"   | "Parameter 'from' must be a valid ISO local date-time"
        "summary"      | "to"        | "bad-date"   | "Parameter 'to' must be a valid ISO local date-time"
    }

    @Unroll
    def "rejects reversed date range on #endpoint"() {
        when:
        def response = mockMvc.perform(
                get("/accounts/PLN-1/${endpoint}")
                        .param("from", "2025-02-01T00:00:00")
                        .param("to", "2025-01-01T00:00:00"))

        then:
        0 * repository._
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))
                .andExpect(jsonPath('$.message').value("'from' must not be after 'to'"))

        where:
        endpoint << ["transactions", "summary"]
    }

    def "rejects reversed amount range"() {
        when:
        def response = mockMvc.perform(get("/accounts/PLN-1/transactions")
                .param("minAmount", "200")
                .param("maxAmount", "100"))

        then:
        0 * repository._
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))
                .andExpect(jsonPath('$.message')
                        .value("'minAmount' must not be greater than 'maxAmount'"))
    }

    def "equal date and amount bounds reach the repository"() {
        when:
        def response = mockMvc.perform(get("/accounts/PLN-1/transactions")
                .param("from", "2025-01-01T00:00:00")
                .param("to", "2025-01-01T00:00:00")
                .param("minAmount", "100.00")
                .param("maxAmount", "100.00"))

        then:
        1 * repository.findAll(_ as Specification, _ as Pageable) >> Page.empty()
        0 * repository._
        response.andExpect(status().isOk())
                .andExpect(jsonPath('$.totalElements').value(0))
    }

    def "summary still accepts a single lower date bound"() {
        when:
        def response = mockMvc.perform(get("/accounts/PLN-1/summary")
                .param("from", "2025-01-01T00:00:00"))

        then:
        1 * repository.findByAccountNumberAndCreatedAtBetweenOrderByCreatedAtDesc(
                "PLN-1",
                java.time.LocalDateTime.parse("2025-01-01T00:00:00"),
                java.time.LocalDateTime.MAX,
                _ as Pageable) >> Page.empty()
        0 * repository._
        response.andExpect(status().isOk())
                .andExpect(jsonPath('$.transactionCount').value(0))
    }
}
```

Tutaj mockowane jest repozytorium, **nie serwis**: test obejmuje parsowanie,
walidację i mapowanie błędu na HTTP. `0 * repository._` potwierdza, że
niepoprawny filtr nie uruchamia zapytania. Ten test nie sprawdza działania
SQL ani rzeczywistego filtrowania danych — do tego służą testy integracyjne.

## 5. Uruchom testy

Najpierw test wycinka MVC bez bazy:

```powershell
.\gradlew.bat test --tests "com.delta.bank.api.controller.TransactionHistoryFilterValidationSpec" --tests "com.delta.bank.api.controller.TransactionControllerConversionSpec"
```

Następnie, przy uruchomionej testowej bazie PostgreSQL `delta_test` na
porcie `5433`, uruchom istniejące testy filtrów:

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionHistorySpecificationsSpec" --tests "com.delta.bank.TransactionHistoryPaginationSpec"
```

Testy integracyjne czyszczą tabele testowej bazy; nie kieruj ich na bazę
produkcyjną ani inną bazę z potrzebnymi danymi.

## Eksperymenty

1. Porównaj HTTP dla `page=abc` i `from=abc`. Pierwszy błąd powstaje
   podczas wiązania argumentów MVC, drugi — w serwisie.
2. Sprawdź datę ze strefą, np. `2025-01-01T10:00:00Z`.
   Czy odpowiada kontraktowi `LocalDateTime`?
3. Dodaj test tylko z `maxAmount`, a potem tylko z `to`. Sprawdź wyniki
   na rzeczywistych danych, a nie tylko wywołanie mocka.
4. Zastanów się, jak uzupełnić testy o równość granic dat i kwot na danych
   w bazie oraz o transakcje leżące tuż poza zakresem.

## Pytania kontrolne

1. Dlaczego handler `MethodArgumentTypeMismatchException` z Laba 54 nie
   obsługuje parsowania `from` wykonywanego w serwisie?
2. Dlaczego należy przekazać pierwotny wyjątek jako `cause`, ale nie
   zwracać jego komunikatu klientowi?
3. Dlaczego `null` i niepoprawny tekst nie powinny oznaczać tego samego?
4. Dlaczego test z mockiem repozytorium nie dowodzi poprawności zapytania SQL?
5. Dlaczego walidację zakresu dat warto współdzielić między historią
   i podsumowaniem?

## Do zapamiętania

- Błędy parsowania danych wejściowych zamieniaj na czytelny kontrakt API.
- Obsługuj konkretne wyjątki i nie ujawniaj surowych wartości klienta.
- Waliduj zakres przed odwołaniem do repozytorium.
- Test MVC z prawdziwym serwisem i mockiem repozytorium nie zastępuje testu bazy.
