# Lab 57 — Flyway i PostgreSQL: indeks dla historii transakcji

## Dlaczego ten temat?

W Labach 52–56 zbudowałeś i przetestowałeś filtrowanie oraz paginację
historii. Teraz przyjrzymy się temu, jak baza wyszukuje i sortuje dane.

Historia zawsze jest ograniczona do numeru konta. Domyślne sortowanie z
Laba 53 używa `createdAt` i rozstrzyga remisy przez `id`. W aktualnych
migracjach indeks z Laba dotyczącego idempotencji dotyczy innego zapytania:
klucza `transfer_request_id`, konta i typu. Nie zastępuje on indeksu
dopasowanego do domyślnego odczytu historii.

W tym labie dodasz **nową migrację Flyway** z indeksem, sprawdzisz jej
obecność w PostgreSQL i poznasz `EXPLAIN`. Nie zmieniaj endpointu,
specyfikacji ani reguł biznesowych.

**Wymagania:** wykonany Lab 53, testy z Laba 56 i dedykowana testowa baza
PostgreSQL `delta_test` na porcie `5433`. Nie zmieniaj zależności ani wersji
projektu.

## 1. Zrozum zapytanie

Uproszczony odpowiednik domyślnego odczytu historii:

```sql
SELECT id, account_number, created_at
FROM bank_transactions
WHERE account_number = 'PLN-5601'
ORDER BY created_at DESC, id DESC
LIMIT 20;
```

Indeks B-tree `(account_number, created_at, id)` może pomóc bazie znaleźć
wiersze jednego konta i przejść po nich w wymaganej kolejności. Dla stałego
`account_number` PostgreSQL może czytać indeks również wstecz, aby uzyskać
kolejność `created_at DESC, id DESC`.

To nie jest gwarancja użycia indeksu ani szybszego wykonania każdego
zapytania. Decyduje planista na podstawie m.in. liczby wierszy i statystyk.
Sortowanie po `amount`, `type` lub `status` ma inne wymagania i nie musi
korzystać z tego indeksu do sortowania.

## 2. Dodaj migrację

Sprawdź, czy ostatnia migracja w `src\main\resources\db\migration` ma
numer `V6`. Jeśli tak, utwórz:

`src\main\resources\db\migration\V7__index_transaction_history.sql`

```sql
CREATE INDEX ix_bank_transactions_account_created_id
    ON bank_transactions (account_number, created_at, id);
```

Jeżeli masz już migrację `V7`, wybierz kolejny wolny numer i odpowiednio
zmień nazwę wersji w dalszych instrukcjach. Nie modyfikuj już zastosowanych
migracji `V1`–`V6`: Flyway kontroluje ich sumy kontrolne.

Indeks jest dodatkową strukturą w bazie. Przyspiesza niektóre odczyty
kosztem miejsca i dodatkowej pracy przy zapisie. Nie zmienia liczby ani
wartości transakcji. Zwykłe `CREATE INDEX` może blokować zapisy podczas
budowy indeksu na istniejącej tabeli; dla dużej produkcyjnej bazy sposób
wdrożenia wymaga osobnego zaplanowania.

## 3. Sprawdź migrację testem integracyjnym

Utwórz:
`src\test\groovy\com\delta\bank\TransactionHistoryIndexSpec.groovy`

```groovy
package com.delta.bank

class TransactionHistoryIndexSpec extends BaseIntegrationSpec {

    def "Flyway creates the transaction history index in the expected column order"() {
        when:
        def definition = jdbcTemplate.queryForObject(
                """select indexdef
                   from pg_indexes
                   where schemaname = current_schema()
                     and tablename = 'bank_transactions'
                     and indexname = 'ix_bank_transactions_account_created_id'""",
                String)

        then:
        definition.contains("USING btree (account_number, created_at, id)")
    }

    def "Flyway records the successful migration"() {
        when:
        def successful = jdbcTemplate.queryForObject(
                """select success
                   from flyway_schema_history
                   where version = ? and type = 'SQL'""",
                Boolean, "7")

        then:
        successful
    }
}
```

Jeżeli użyłeś innego numeru migracji, zamień `"7"` w teście. Brak indeksu
lub wpisu Flyway powoduje błąd testu — nie zastępuj go wartością domyślną.

Pierwszy test sprawdza **obecność i kolejność kolumn** indeksu, a drugi
potwierdza wpis o migracji. Żaden z nich nie dowodzi, że planista wybierze
indeks dla konkretnego zapytania lub że zapytanie będzie szybsze.

## 4. Uruchom testy

`BaseIntegrationSpec` przed każdym testem wykonuje `TRUNCATE` tabel
`bank_transactions` i `bank_accounts`. Upewnij się, że `delta_test` jest
dedykowaną bazą testową, nie zawiera potrzebnych danych i nie jest używana
równolegle przez inne testy.

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionHistoryIndexSpec" --tests "com.delta.bank.TransactionHistoryBoundariesSpec" --tests "com.delta.bank.TransactionHistoryPaginationSpec"
```

Nowy test sprawdza strukturę bazy, a istniejące testy potwierdzają, że po
dodaniu indeksu wyniki filtrów i paginacji pozostają poprawne.

## 5. Obejrzyj plan zapytania

Po zastosowaniu migracji użyj testowego kontenera:

```powershell
docker compose -f docker-compose.test.yml exec postgres-test psql -U delta -d delta_test -c "EXPLAIN (ANALYZE, BUFFERS) SELECT id, account_number, created_at FROM bank_transactions WHERE account_number = 'PLN-5601' ORDER BY created_at DESC, id DESC LIMIT 20;"
```

`EXPLAIN ANALYZE` faktycznie wykonuje zapytanie; tutaj jest to tylko `SELECT`.
Sprawdź w wyniku rodzaj operacji (`Seq Scan`, `Index Scan` lub inną),
ewentualny `Sort`, liczbę wierszy i informacje o buforach. Ten plan dotyczy
podanego uproszczonego `SELECT`, a nie automatycznie każdego zapytania
wygenerowanego przez Hibernate. `Page` może też wymagać osobnego zapytania
liczącego wyniki.

Baza po testach może być pusta lub zawierać niewiele rekordów. W takim
przypadku `Seq Scan` jest normalny i nie oznacza, że indeks nie został
utworzony. Wnioski o wydajności wymagają reprezentatywnych danych,
aktualnych statystyk i pomiarów w kontrolowanych warunkach.

## Eksperymenty

1. Porównaj plan powyższego zapytania z wersją `ORDER BY created_at ASC, id ASC`.
2. Sprawdź plan dla sortowania po `amount`. Dlaczego indeks czasu nie musi
   wyeliminować operacji sortowania?
3. Porównaj `LIMIT 20` z zapytaniem zawierającym również duży `OFFSET`.
   Nie wyciągaj wniosków z czasu na pustej bazie.
4. Zastanów się, jak zachowa się indeks podczas wielu zapisów i co należy
   zmierzyć przed dodaniem kolejnych indeksów.

## Pytania kontrolne

1. Dlaczego `account_number` jest pierwszą kolumną indeksu?
2. Po co `id` występuje po `created_at` w sortowaniu i indeksie?
3. Dlaczego PostgreSQL może wybrać skan tabeli mimo istnienia indeksu?
4. Czym test obecności indeksu różni się od pomiaru wydajności?
5. Dlaczego nie należy edytować migracji Flyway zastosowanej wcześniej?
6. Jakie są koszty indeksowania przy operacjach zapisu?

## Do zapamiętania

- Indeks projektuj pod rzeczywiste warunki i kolejność zapytań.
- Flyway utrwala zmianę schematu w kolejnej, wersjonowanej migracji.
- `EXPLAIN` pokazuje plan; `EXPLAIN ANALYZE` wykonuje zapytanie i pokazuje
  dane z wykonania.
- Istnienie indeksu nie gwarantuje jego użycia ani poprawy wydajności.
