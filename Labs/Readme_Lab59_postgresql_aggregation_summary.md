# Lab 59 — PostgreSQL: agregacja podsumowania transakcji

## Dlaczego ten temat?

`TransactionHistoryService.getSummary(...)` pobiera wszystkie pasujące
transakcje do pamięci aplikacji, a następnie liczy sumy w Javie. Dla dużej
historii może to oznaczać przesłanie i utworzenie wielu obiektów tylko po to,
żeby uzyskać kilka liczb.

W tym labie poznasz `COUNT`, `SUM`, `FILTER` i `COALESCE`. Napiszesz zapytanie
agregujące w PostgreSQL oraz porównasz jego wynik z **obecną implementacją
serwisu**. To przygotowanie do ewentualnej refaktoryzacji — w tym labie
nie zmieniasz kodu produkcyjnego ani kontraktu API.

**Wymagania:** wykonane Laby 55–57 oraz PostgreSQL używany do testów.
Nie zmieniaj wersji Javy, Spring Boot, Groovy, Spocka ani zależności.

## 1. Poznaj istniejące zasady podsumowania

Przeczytaj `getSummary(...)` w:
`src\main\java\com\delta\bank\application\service\TransactionHistoryService.java`.

Obecna metoda:

- liczy **wszystkie** transakcje konta we wskazanym zakresie dat;
- sumuje kwoty transakcji typu `DEPOSIT` jako `totalDeposits`;
- sumuje kwoty transakcji typu `WITHDRAW` jako `totalWithdrawals`;
- liczy `netChange` jako `totalDeposits - totalWithdrawals`.

Ważny szczegół: `TRANSFER_IN` i `TRANSFER_OUT` zwiększają liczbę transakcji,
ale obecnie nie zwiększają żadnej z dwóch sum. Metoda nie filtruje też po
statusie. To **opis obecnego zachowania**, a nie rekomendacja księgowa.
W labie zachowujemy je bez zmian. Zastanów się później, czy tak powinien
wyglądać docelowy kontrakt biznesowy.

`from` i `to` są opcjonalne, a ich granice są włączne. Dla pustego wyniku
liczba transakcji oraz obie sumy powinny być równe zeru.

## 2. Rozłóż agregację na części

Przykładowe wyrażenia PostgreSQL:

```sql
COUNT(*)
```

Liczy wiersze po zastosowaniu `WHERE`.

```sql
SUM(amount) FILTER (WHERE type = 'DEPOSIT')
```

Sumuje tylko kwoty depozytów, ale **nie usuwa innych wierszy** z
`COUNT(*)`. Dla pustego zbioru wejściowego `SUM` zwraca `NULL`, więc
użyj:

```sql
COALESCE(SUM(amount) FILTER (WHERE type = 'DEPOSIT'), 0)
```

Analogicznie policz wypłaty. Nie przenoś filtrów typu do głównego `WHERE`:
wtedy liczba transakcji przestałaby obejmować przelewy.

## 3. Dodaj test porównujący SQL z serwisem

Utwórz:
`src\test\groovy\com\delta\bank\TransactionSummaryAggregationSpec.groovy`

```groovy
package com.delta.bank

import com.delta.bank.application.service.TransactionHistoryService
import org.springframework.beans.factory.annotation.Autowired
import spock.lang.Unroll

import java.sql.Timestamp
import java.time.LocalDateTime

class TransactionSummaryAggregationSpec extends BaseIntegrationSpec {

    private static final String ACCOUNT = "PLN-5901"
    private static final String OTHER = "PLN-5902"

    @Autowired
    TransactionHistoryService historyService

    def setup() {
        insertTransaction(ACCOUNT, "DEPOSIT", "50.00", "POSTED",
                "2025-01-01T10:00:00")
        insertTransaction(ACCOUNT, "WITHDRAW", "10.00", "POSTED",
                "2025-01-01T11:00:00")
        insertTransaction(ACCOUNT, "TRANSFER_IN", "30.00", "POSTED",
                "2025-01-01T12:00:00")
        insertTransaction(ACCOUNT, "TRANSFER_OUT", "8.00", "POSTED",
                "2025-01-01T13:00:00")
        insertTransaction(ACCOUNT, "DEPOSIT", "100.00", "REJECTED",
                "2025-01-01T14:00:00")
        insertTransaction(OTHER, "DEPOSIT", "999.00", "POSTED",
                "2025-01-01T11:00:00")
    }

    private void insertTransaction(String account, String type, String amount,
                                   String status, String date) {
        def timestamp = Timestamp.valueOf(LocalDateTime.parse(date))
        jdbcTemplate.update(
                """insert into bank_transactions
                   (account_number, type, amount, currency, description,
                    status, created_at, updated_at)
                   values (?, ?, ?, ?, ?, ?, ?, ?)""",
                account, type, new BigDecimal(amount), "PLN", "lab-59",
                status, timestamp, timestamp)
    }

    private Map<String, Object> aggregate(
            String account, String from, String to) {
        Timestamp fromTimestamp =
                from == null ? null : Timestamp.valueOf(LocalDateTime.parse(from))
        Timestamp toTimestamp =
                to == null ? null : Timestamp.valueOf(LocalDateTime.parse(to))

        jdbcTemplate.queryForMap(
                """select count(*) as transaction_count,
                          coalesce(sum(amount) filter (where type = 'DEPOSIT'), 0)
                              as total_deposits,
                          coalesce(sum(amount) filter (where type = 'WITHDRAW'), 0)
                              as total_withdrawals
                   from bank_transactions
                   where account_number = ?
                     and (cast(? as timestamp) is null
                          or created_at >= cast(? as timestamp))
                     and (cast(? as timestamp) is null
                          or created_at <= cast(? as timestamp))""",
                account, fromTimestamp, fromTimestamp, toTimestamp, toTimestamp)
    }

    @Unroll
    def "SQL and service agree for account=#account from=#from to=#to"() {
        when:
        def sql = aggregate(account, from, to)
        def summary = historyService.getSummary(account, from, to)

        then:
        sql.transaction_count == expectedCount
        sql.total_deposits.compareTo(new BigDecimal(expectedDeposits)) == 0
        sql.total_withdrawals.compareTo(new BigDecimal(expectedWithdrawals)) == 0

        summary.accountNumber() == account
        summary.transactionCount() == expectedCount
        summary.totalDeposits().compareTo(new BigDecimal(expectedDeposits)) == 0
        summary.totalWithdrawals().compareTo(new BigDecimal(expectedWithdrawals)) == 0
        summary.netChange().compareTo(new BigDecimal(expectedNet)) == 0

        where:
        account | from                  | to                    | expectedCount | expectedDeposits | expectedWithdrawals | expectedNet
        ACCOUNT | null                  | null                  | 5             | "150.00"         | "10.00"             | "140.00"
        ACCOUNT | "2025-01-01T11:00:00" | null                  | 4             | "100.00"         | "10.00"             | "90.00"
        ACCOUNT | null                  | "2025-01-01T12:00:00" | 3             | "50.00"          | "10.00"             | "40.00"
        ACCOUNT | "2025-01-01T10:00:00" | "2025-01-01T12:00:00" | 3             | "50.00"          | "10.00"             | "40.00"
        ACCOUNT | "2025-01-01T12:00:00" | "2025-01-01T12:00:00" | 1             | "0.00"           | "0.00"              | "0.00"
        ACCOUNT | "2026-01-01T00:00:00" | null                  | 0             | "0.00"           | "0.00"              | "0.00"
        "NONE"  | null                  | null                  | 0             | "0.00"           | "0.00"              | "0.00"
    }
}
```

Do testu wstawiamy rekordy bezpośrednio przez JDBC, aby ustalić daty i typy
bez zależności od zegara. Są to dane testujące **odczyt**, nie dowód, że
operacje bankowe pozwalają utworzyć takie transakcje lub statusy.

`CAST(? AS timestamp)` pozwala PostgreSQL rozpoznać typ również wtedy,
gdy parametr jest `null`. Każda granica występuje w zapytaniu dwa razy:
raz do sprawdzenia, czy jej nie podano, i raz do porównania z `created_at`.
Parametry są przekazywane osobno — nie składamy SQL z tekstu użytkownika.

Każdy wiersz tabeli sprawdza **zarówno wynik SQL, jak i serwisu względem
konkretnych oczekiwań**. Nie wystarczy, żeby dwie implementacje tylko
zgadzały się ze sobą: mogłyby popełniać ten sam błąd.

Zwróć uwagę na `REJECTED`: obecny serwis również sumuje ten depozyt.
Wiersz z przelewem o godzinie 12:00 pokazuje natomiast, że licznik może
wynosić 1, mimo że obie sumy wynoszą 0.

## 4. Uruchom test

`BaseIntegrationSpec` przed każdym przypadkiem czyści tabele
`bank_transactions` i `bank_accounts`. Upewnij się, że `delta_test` na
porcie `5433` jest dedykowaną bazą testową, nie zawiera potrzebnych danych
i nie jest współdzielona z równolegle uruchomionymi testami.

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionSummaryAggregationSpec" --tests "com.delta.bank.TransactionSummarySpec"
```

Pierwszy test sprawdza zapytanie SQL i serwis na kontrolowanych danych.
Drugi sprawdza istniejącą odpowiedź endpointu HTTP.

## 5. Zastanów się nad następnym krokiem

Zapytanie w teście zwraca jeden wiersz agregatów zamiast listy encji.
Ewentualne przeniesienie go do repozytorium i użycie w serwisie wymaga
osobnego zadania: trzeba zachować walidację, typy wyników i kontrakt API.
Nie wykonuj tej refaktoryzacji w tym labie.

W szczególności `COUNT(*)` w PostgreSQL ma typ `bigint`, a obecne
`TransactionSummaryResponse.transactionCount` ma typ `int`. Przy przyszłej
zmianie nie używaj bezrefleksyjnie zawężającego rzutowania: przepełnienie
musi być jawnie obsłużone albo kontrakt musi zostać świadomie zmieniony.

Mniej danych przesłanych do aplikacji nie oznacza automatycznie szybszego
zapytania dla każdego przypadku. Wydajność trzeba zmierzyć na
reprezentatywnych danych i uwzględnić plan zapytania.

## Eksperymenty

1. Tymczasowo usuń `COALESCE` i sprawdź wynik dla nieistniejącego konta.
   Przywróć go po eksperymencie.
2. Przenieś `type = 'DEPOSIT'` do głównego `WHERE` i zobacz, dlaczego
   zmienia się `transaction_count`. Potem przywróć oryginalne zapytanie.
3. Dodaj przypadek, w którym `from` i `to` obejmują tylko wypłatę.
4. Zastanów się, jak zmieniłyby się wymagania, gdyby biznes chciał
   wykluczyć `REJECTED` albo uwzględnić przelewy w `netChange`. To byłaby
   zmiana kontraktu, nie tylko optymalizacja.

## Pytania kontrolne

1. Czym `FILTER` przy `SUM` różni się od warunku w głównym `WHERE`?
2. Dlaczego `SUM` dla pustego wyniku wymaga `COALESCE`, a `COUNT(*)` nie?
3. Dlaczego porównujemy `BigDecimal` przez `compareTo`, a nie zakładamy
   identyczną skalę?
4. Dlaczego rekord przelewu może zwiększyć licznik, ale nie obie sumy?
5. Czy `netChange` w obecnym API jest zmianą całego salda uwzględniającą
   wszystkie typy transakcji?
6. Dlaczego zgodność wyników nie wystarcza do wykazania poprawy wydajności?

## Do zapamiętania

- Agregacja w bazie może ograniczyć liczbę danych przesyłanych do aplikacji.
- `COUNT`, `SUM`, `FILTER` i `COALESCE` mają różne role.
- Optymalizacja powinna zachować istniejące zasady biznesowe i kontrakt API.
- Granice, puste wyniki, inne typy i statusy wymagają jawnych testów.
