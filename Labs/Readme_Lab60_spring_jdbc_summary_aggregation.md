# Lab 60 — Spring JDBC: podsumowanie liczone w bazie

## Dlaczego ten temat?

W Labie 59 porównałeś zapytanie agregujące SQL z `getSummary(...)`.
Obecnie serwis pobiera wszystkie pasujące encje, żeby policzyć ich sumy
w Javie. W tym labie podłączysz agregację PostgreSQL do aplikacji przez
`JdbcTemplate`. Baza zwróci jeden wiersz z licznikiem i sumami, bez
pobierania listy transakcji.

Zachowasz aktualny kontrakt: licznik obejmuje wszystkie typy i statusy,
sumy obejmują odpowiednio `DEPOSIT` i `WITHDRAW`, granice dat są włączne,
a brak wyników daje zera. Nie jest to zmiana zasad biznesowych.

**Wymagania:** wykonany Lab 59 i poprawione jednostronne zakresy w
`getSummary(...)`. Nie zmieniaj wersji Javy, Spring Boot ani zależności.
`JdbcTemplate` jest już dostępny w projekcie.

## 1. Wynik agregacji

Utwórz:
`src\main\java\com\delta\bank\domain\TransactionSummaryTotals.java`

```java
package com.delta.bank.domain;

import java.math.BigDecimal;

public record TransactionSummaryTotals(
        long transactionCount,
        BigDecimal totalDeposits,
        BigDecimal totalWithdrawals
) {}
```

To wewnętrzny wynik zapytania, nie nowy format odpowiedzi HTTP.
PostgreSQL zwraca `COUNT(*)` jako `bigint`, dlatego używamy `long`.
W istniejącym DTO HTTP licznik pozostaje typu `int`.

## 2. Repozytorium agregujące z `JdbcTemplate`

Utwórz:
`src\main\java\com\delta\bank\domain\TransactionSummaryRepository.java`

```java
package com.delta.bank.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameterValue;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.Objects;

@Repository
public class TransactionSummaryRepository {

    private final JdbcTemplate jdbcTemplate;

    public TransactionSummaryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public TransactionSummaryTotals summarize(
            String accountNumber, LocalDateTime from, LocalDateTime to) {

        var fromParameter = new SqlParameterValue(
                Types.TIMESTAMP, from == null ? null : Timestamp.valueOf(from));
        var toParameter = new SqlParameterValue(
                Types.TIMESTAMP, to == null ? null : Timestamp.valueOf(to));

        return Objects.requireNonNull(jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) AS transaction_count,
                       COALESCE(SUM(amount) FILTER (WHERE type = 'DEPOSIT'), 0)
                           AS total_deposits,
                       COALESCE(SUM(amount) FILTER (WHERE type = 'WITHDRAW'), 0)
                           AS total_withdrawals
                FROM bank_transactions
                WHERE account_number = ?
                  AND (CAST(? AS timestamp) IS NULL
                       OR created_at >= CAST(? AS timestamp))
                  AND (CAST(? AS timestamp) IS NULL
                       OR created_at <= CAST(? AS timestamp))
                """,
                (rs, rowNum) -> new TransactionSummaryTotals(
                        rs.getLong("transaction_count"),
                        rs.getBigDecimal("total_deposits"),
                        rs.getBigDecimal("total_withdrawals")
                ),
                accountNumber, fromParameter, fromParameter, toParameter, toParameter
        ));
    }
}
```

`SqlParameterValue` jawnie podaje typ SQL także dla `null`. Zapytanie
agregujące bez `GROUP BY` zwraca jeden wiersz również dla pustego zbioru;
`COALESCE` zapewnia wtedy zerowe sumy. Jeśli repozytorium nie dostanie
oczekiwanego wyniku, nie zastępuj błędu zerami.

To osobne repozytorium JDBC: **nie usuwaj** `AccountTransactionRepository`
ani `Specification` używanej przez historię. Zapytanie używa składni
PostgreSQL `FILTER`, więc nie jest przenośne bez zmian na każdą bazę.

## 3. Podłącz repozytorium do serwisu

W `TransactionHistoryService.java` dodaj importy:

```java
import com.delta.bank.domain.TransactionSummaryRepository;
import com.delta.bank.domain.TransactionSummaryTotals;
```

Obok istniejącego pola `repository` dodaj:

```java
private final TransactionSummaryRepository summaryRepository;
```

Zastąp konstruktor:

```java
public TransactionHistoryService(
        AccountTransactionRepository repository,
        TransactionSummaryRepository summaryRepository) {
    this.repository = repository;
    this.summaryRepository = summaryRepository;
}
```

Następnie zastąp **całą metodę** `getSummary(...)`:

```java
public TransactionSummaryResponse getSummary(String accountNumber, String from, String to) {
    LocalDateTime fromDate = parseDateTime(from, "from");
    LocalDateTime toDate = parseDateTime(to, "to");
    validateDateRange(fromDate, toDate);

    TransactionSummaryTotals totals = summaryRepository.summarize(
            accountNumber, fromDate, toDate);

    return new TransactionSummaryResponse(
            accountNumber,
            Math.toIntExact(totals.transactionCount()),
            totals.totalDeposits(),
            totals.totalWithdrawals(),
            totals.totalDeposits().subtract(totals.totalWithdrawals())
    );
}
```

`Math.toIntExact(...)` nie pozwala po cichu zawinąć licznika, jeśli wynik
przekroczy zakres `int`. W takiej sytuacji rzuca `ArithmeticException`;
obecny kontrakt nie definiuje dla tego przypadku specjalnej odpowiedzi HTTP.
Zmiana DTO na `long` wymagałaby osobnej decyzji o kontrakcie.

Usuń nieużywany import `java.util.List`, jeśli nie jest już potrzebny.
Nie zmieniaj `getTransactions(...)` ani parserów i walidacji.

## 4. Dostosuj test MVC z Laba 55

W pliku:
`src\test\groovy\com\delta\bank\api\controller\TransactionHistoryFilterValidationSpec.groovy`

Dodaj importy:

```groovy
import com.delta.bank.domain.TransactionSummaryRepository
import com.delta.bank.domain.TransactionSummaryTotals
import java.time.LocalDateTime
```

Obok istniejącego `@SpringBean AccountTransactionRepository repository`
dodaj mock nowej zależności:

```groovy
@SpringBean
TransactionSummaryRepository summaryRepository = Mock()
```

W testach **nieprawidłowego parametru** i **odwróconego zakresu dat**
dodaj w bloku `then:`:

```groovy
0 * summaryRepository._
```

Dzięki temu sprawdzisz, że także nowa ścieżka nie wykonuje zapytania dla
niepoprawnych danych. Pozostaw istniejące `0 * repository._`.

Zastąp cały test `summary nadal akceptuje pojedynczą dolną granicę daty`:

```groovy
def "summary nadal akceptuje pojedynczą dolną granicę daty"() {
    when:
    def response = mockMvc.perform(get("/accounts/PLN-1/summary")
            .param("from", "2025-01-01T00:00:00"))

    then:
    1 * summaryRepository.summarize(
            "PLN-1", LocalDateTime.parse("2025-01-01T00:00:00"), null) >>
            new TransactionSummaryTotals(0L, BigDecimal.ZERO, BigDecimal.ZERO)
    0 * repository._
    0 * summaryRepository._
    response.andExpect(status().isOk())
            .andExpect(jsonPath('$.transactionCount').value(0))
}
```

Test z równymi granicami na endpointzie **historii** pozostaje bez zmian:
nadal używa `AccountTransactionRepository.findAll(...)`.

## 5. Sprawdź przepełnienie licznika

Utwórz:
`src\test\groovy\com\delta\bank\TransactionSummaryOverflowSpec.groovy`

```groovy
package com.delta.bank

import com.delta.bank.application.service.TransactionHistoryService
import com.delta.bank.domain.AccountTransactionRepository
import com.delta.bank.domain.TransactionSummaryRepository
import com.delta.bank.domain.TransactionSummaryTotals
import spock.lang.Specification

class TransactionSummaryOverflowSpec extends Specification {

    def "summary fails explicitly when count exceeds int range"() {
        given:
        def historyRepository = Mock(AccountTransactionRepository)
        def summaryRepository = Mock(TransactionSummaryRepository)
        def service = new TransactionHistoryService(historyRepository, summaryRepository)

        when:
        service.getSummary("PLN-1", null, null)

        then:
        1 * summaryRepository.summarize("PLN-1", null, null) >>
                new TransactionSummaryTotals(
                        2147483648L, BigDecimal.ZERO, BigDecimal.ZERO)
        0 * historyRepository._
        thrown(ArithmeticException)
    }
}
```

Mock pozwala sprawdzić przepełnienie bez tworzenia miliardów wierszy.
Test dotyczy serwisu, nie sprawdza sposobu mapowania wyjątku na HTTP.

## 6. Uruchom testy

Najpierw testy bez PostgreSQL:

```powershell
.\gradlew.bat test --tests "com.delta.bank.TransactionSummaryOverflowSpec" --tests "com.delta.bank.api.controller.TransactionHistoryFilterValidationSpec"
```

Następnie testy na rzeczywistej bazie:

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionSummaryAggregationSpec" --tests "com.delta.bank.TransactionSummarySpec" --tests "com.delta.bank.TransactionHistoryBoundariesSpec"
```

`BaseIntegrationSpec` czyści tabele `bank_transactions` i `bank_accounts`
w `delta_test` na porcie `5433`. Używaj tylko dedykowanej bazy testowej;
nie uruchamiaj testów czyszczących tę samą bazę równolegle.

Test z Laba 59 porównuje serwis z osobnym zapytaniem SQL oraz konkretnymi
oczekiwaniami: obejmuje brak granic, jednostronne zakresy, równe granice,
inne konto, pusty wynik, przelewy i status `REJECTED`. Test HTTP sprawdza
zachowany format odpowiedzi.

## Eksperymenty

1. Zmień na chwilę filtr sumy depozytów w SQL i sprawdź, który przypadek
   z Laba 59 wykrywa różnicę. Przywróć kod po eksperymencie.
2. Sprawdź przez `EXPLAIN (ANALYZE, BUFFERS)` podobne zapytanie na
   reprezentatywnych danych testowych. Nie zakładaj poprawy czasu bez pomiaru.
3. Porównaj liczbę wierszy przesyłanych do aplikacji przez stare rozwiązanie
   i nową agregację. Baza nadal musi przetworzyć pasujące dane.

## Pytania kontrolne

1. Dlaczego agregacja zwraca wiersz również wtedy, gdy nic nie pasuje?
2. Po co jawnie oznaczać parametr `null` jako `Types.TIMESTAMP`?
3. Dlaczego `COUNT(*)` mapujemy najpierw na `long`?
4. Czym `Math.toIntExact` różni się od rzutowania `(int)`?
5. Czy ten lab zmienia traktowanie statusu `REJECTED` lub przelewów?
6. Dlaczego test z mockiem repozytorium nie zastępuje testu PostgreSQL?

## Do zapamiętania

- Agregację można przenieść do bazy bez zmieniania kontraktu odpowiedzi.
- Parametryzuj SQL i testuj opcjonalne granice także na prawdziwej bazie.
- Mapowanie typów i przepełnienie liczników są częścią poprawności.
- Jeden wiersz wyniku nie jest sam w sobie dowodem poprawy wydajności.
