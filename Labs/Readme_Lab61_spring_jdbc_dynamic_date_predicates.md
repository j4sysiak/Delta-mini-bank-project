# Lab 61 — Spring JDBC: dynamiczne predykaty dat w agregacji

## Dlaczego ten temat?

W Labie 60 przeniosłeś podsumowanie do PostgreSQL przez `JdbcTemplate`.
Zapytanie obsługuje opcjonalne daty przy pomocy warunków w rodzaju
`(:from IS NULL OR created_at >= :from)`. Daje to jedno stałe zapytanie,
ale wiąże każdą datę dwukrotnie i umieszcza `OR` w predykacie.

W tym labie zbudujesz zapytanie, które dodaje warunki `created_at` tylko,
gdy granica została podana. Wartości nadal będą przekazywane jako nazwane
parametry — nigdy nie sklejaj wartości klienta z tekstem SQL.

To ćwiczenie zmienia sposób budowania zapytania, nie kontrakt podsumowania:
licznik, sumy, statusy, typy transakcji i włączne granice pozostają zgodne
z Labami 59–60. Nie zakładaj z góry, że nowy SQL będzie szybszy; sprawdzisz
plan i zmierzysz go na danych testowych.

**Wymagania:** wykonane Laby 59–60, nowy `TransactionSummaryRepository`
używający `JdbcTemplate`, testy agregacji z Laba 59 oraz indeks historii
z Laba 57. Nie zmieniaj wersji Javy, Spring Boot ani zależności.

## 1. Zmień implementację repozytorium

Otwórz:
`src\main\java\com\delta\bank\domain\TransactionSummaryRepository.java`

Zastąp importy związane z `JdbcTemplate` i parametrami pozycjonalnymi
następującymi:

```java
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.Objects;
```

Zmień pole i konstruktor tak, aby wstrzykiwał `NamedParameterJdbcTemplate`:

```java
private final NamedParameterJdbcTemplate jdbcTemplate;

public TransactionSummaryRepository(NamedParameterJdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
}
```

Zastąp całą metodę `summarize(...)` poniższą wersją:

```java
public TransactionSummaryTotals summarize(
        String accountNumber, LocalDateTime from, LocalDateTime to) {

    StringBuilder sql = new StringBuilder("""
            SELECT COUNT(*) AS transaction_count,
                   COALESCE(SUM(amount) FILTER (WHERE type = 'DEPOSIT'), 0)
                       AS total_deposits,
                   COALESCE(SUM(amount) FILTER (WHERE type = 'WITHDRAW'), 0)
                       AS total_withdrawals
            FROM bank_transactions
            WHERE account_number = :accountNumber
            """);

    MapSqlParameterSource parameters = new MapSqlParameterSource()
            .addValue("accountNumber", accountNumber);

    if (from != null) {
        sql.append(" AND created_at >= :from");
        parameters.addValue(
                "from", Timestamp.valueOf(from), Types.TIMESTAMP);
    }

    if (to != null) {
        sql.append(" AND created_at <= :to");
        parameters.addValue(
                "to", Timestamp.valueOf(to), Types.TIMESTAMP);
    }

    return Objects.requireNonNull(jdbcTemplate.queryForObject(
            sql.toString(),
            parameters,
            (rs, rowNum) -> new TransactionSummaryTotals(
                    rs.getLong("transaction_count"),
                    rs.getBigDecimal("total_deposits"),
                    rs.getBigDecimal("total_withdrawals")
            )
    ));
}
```

Zachowaj klasę `TransactionSummaryRepository` i jej metodę publiczną:
zmieniamy tylko implementację JDBC, nie serwis ani endpoint.

Parametry `:accountNumber`, `:from` i `:to` są wiązane przez Spring JDBC.
Nazwy parametrów są stałymi fragmentami kodu; nie używaj
`sql.append(from)` ani interpolacji wartości. `Types.TIMESTAMP` jawnie
określa typ daty, a `Timestamp.valueOf(...)` zachowuje zgodność z kolumną
PostgreSQL `TIMESTAMP`.

Główne zapytanie ma agregaty bez `GROUP BY`, więc nadal zwraca jeden wiersz
dla pustego wyniku. `COALESCE` zachowuje zerowe sumy. Granice `>=` i `<=`
pozostają włączne.

## 2. Sprawdź każdy wariant zapytania

Po zbudowaniu SQL powinny istnieć cztery warianty:

| `from` | `to` | Predykaty daty |
|---|---|---|
| `null` | `null` | brak |
| podane | `null` | `created_at >= :from` |
| `null` | podane | `created_at <= :to` |
| podane | podane | oba warunki |

W żadnym wariancie nie powinien powstać warunek `OR :from IS NULL`.
Nazwane parametry ułatwiają czytanie zapytania oraz chronią przed
wstrzyknięciem wartości jako kodu SQL.

## 3. Uruchom testy

Najpierw uruchom testy sprawdzające konkretne agregaty, ich zgodność
z serwisem, statusy i daty:

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionSummaryAggregationSpec" --tests "com.delta.bank.TransactionSummarySpec" --tests "com.delta.bank.TransactionSummaryOverflowSpec"
```

`BaseIntegrationSpec` czyści tabele w `delta_test` na porcie `5433`.
Używaj tylko dedykowanej bazy testowej i nie uruchamiaj testów czyszczących
ją równolegle.

Jeśli w teście MVC z Laba 60 serwis otrzymuje mock `TransactionSummaryRepository`,
jego publiczna metoda `summarize(accountNumber, from, to)` nie zmieniła
sygnatury i mockowanie powinno pozostać bez zmian.

Testy Laba 59 są ważnym niezależnym punktem odniesienia: sprawdzają
konkretne oczekiwania, zamiast tylko porównywać nową implementację z nią
samą. Uwzględniają obie jednostronne granice, równe granice, pusty wynik,
inne konto, transfery i status `REJECTED`.

## 4. Obejrzyj wygenerowany SQL

Dodaj tymczasowo logger dla `org.springframework.jdbc.core` lub ustaw
breakpoint w `summarize(...)` i sprawdź tekst zapytania oraz zawartość
`MapSqlParameterSource` dla każdego z czterech wariantów. Nie loguj
wrażliwych wartości parametrów w kodzie produkcyjnym.

Możesz też skorzystać z logowania SQL JDBC w środowisku testowym, ale
upewnij się, że pokazuje oddzielnie szablon i wiązane parametry. Po
eksperymencie usuń tymczasową konfigurację logowania.

## 5. Porównaj plany, ale nie zakładaj wyniku

Dla porównania możesz uruchomić przez `psql` zapytania z konkretnymi
wartościami:

```powershell
docker compose -f docker-compose.test.yml exec postgres-test psql -U delta -d delta_test -c "EXPLAIN (ANALYZE, BUFFERS) SELECT COUNT(*), COALESCE(SUM(amount) FILTER (WHERE type = 'DEPOSIT'), 0), COALESCE(SUM(amount) FILTER (WHERE type = 'WITHDRAW'), 0) FROM bank_transactions WHERE account_number = 'PLN-5901' AND created_at >= TIMESTAMP '2025-01-01 10:00:00' AND created_at <= TIMESTAMP '2025-01-01 12:00:00';"
```

Porównaj z wariantem bez granic i z dotychczasowym zapytaniem zawierającym
opcjonalne `OR`. Zwróć uwagę, że `EXPLAIN ANALYZE` faktycznie wykonuje
zapytanie. Testowa baza po zakończeniu testów może być pusta, więc plany
mogą pokazywać `Seq Scan`; nie jest to dowód błędu ani poprawy.

Przy małej tabeli PostgreSQL często wybiera skan tabeli. Przy większej
liczbie wierszy wybór zależy od statystyk, selektywności i dostępnych
indeksów. Indeks z Laba 57 wspiera konto i kolejność czasu, ale zapytanie
agregujące może nadal potrzebować odczytać kwoty z tabeli. Mierz na
reprezentatywnych danych i nie dodawaj indeksów bez uzasadnienia.

## Eksperymenty

1. Zarejestruj SQL dla czterech kombinacji granic i sprawdź, czy SQL
   zawiera dokładnie wymagane predykaty.
2. Tymczasowo zamień `>=` na `>` i uruchom test z równą dolną granicą.
   Przywróć operator `>=`.
3. Tymczasowo sklej wartość konta do SQL i sprawdź, dlaczego parametryzacja
   powinna pozostać obowiązkowa. Nie uruchamiaj testu z nieufnym tekstem
   przeciwko bazie produkcyjnej.
4. Porównaj plany z małą i większą liczbą rekordów, pamiętając o
   reprezentatywności danych i statystyk.

## Pytania kontrolne

1. Co w zapytaniu zależy od danych, a co jest składane jako stała struktura SQL?
2. Dlaczego dynamiczne dokładanie fragmentu `AND created_at ...` nie jest
   tym samym co konkatenowanie wartości użytkownika do SQL?
3. Dlaczego jawnie ustawiamy typ `TIMESTAMP` dla wartości daty?
4. Jak zachować semantykę włącznych granic?
5. Czy usunięcie `OR` gwarantuje szybsze wykonanie? Co trzeba zmierzyć?
6. Dlaczego agregat może być szybszy od pobierania encji, a nadal wymagać
   odczytania wielu wierszy?

## Do zapamiętania

- Dynamicznie buduj strukturę zapytania, ale wartości zawsze binduj.
- Dodawaj opcjonalne predykaty tylko wtedy, gdy podano granicę.
- Zachowuj testy wyniku i puste przypadki przy zmianie warstwy dostępu.
- Prostszy predykat może ułatwić planowanie, ale wydajność potwierdza pomiar.
