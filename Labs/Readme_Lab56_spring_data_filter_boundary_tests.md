# Lab 56 — Spring Data JPA: testy granic filtrów na PostgreSQL

## Dlaczego ten temat?

W Labach 52 i 55 dodałeś filtrowanie historii oraz walidację parametrów.
Dotychczasowy test zakresu dat korzysta z bardzo szerokiego przedziału,
który obejmuje wszystkie transakcje. Może więc przejść nawet wtedy, gdy
filtr daty w ogóle nie działa.

W tym labie przygotujesz **deterministyczne dane** i przetestujesz prawdziwe
zapytania JPA na PostgreSQL: osobne granice, wartości dokładnie na granicy,
łączenie kryteriów, izolację kont i paginację. Nie zmieniaj kodu produkcyjnego.

**Wymagania:** wykonane Laby 52, 53 i 55 oraz testowy PostgreSQL.
Nie zmieniaj wersji Javy, Spring Boot, Groovy ani zależności.

## 1. Zaplanuj dane

Użyj transakcji o znanych datach i kwotach:

| Opis | Konto | Typ | `createdAt` | Kwota |
|---|---|---|---|---:|
| before | A | DEPOSIT | 2025-01-01 09:59:59 | 49.99 |
| lower | A | DEPOSIT | 2025-01-01 10:00:00 | 50.00 |
| middle | A | DEPOSIT | 2025-01-01 11:00:00 | 100.00 |
| upper | A | DEPOSIT | 2025-01-01 12:00:00 | 150.00 |
| after | A | DEPOSIT | 2025-01-01 12:00:01 | 150.01 |
| withdrawal | A | WITHDRAW | 2025-01-01 11:00:00 | 100.00 |
| other-account | B | DEPOSIT | 2025-01-01 11:00:00 | 100.00 |

Wiersze `lower` i `upper` leżą dokładnie na granicach dat i kwot.
`before` i `after` są tuż poza nimi. Dwa ostatnie rekordy pozwalają
sprawdzić, czy łączenie warunków nie pomija typu ani numeru konta.

Wartości ustawimy bezpośrednio przez `JdbcTemplate` w **teście**. Dzięki temu
nie zależymy od aktualnego zegara ani od audytu JPA ustawiającego `createdAt`.
Nie wywołujemy `openAccount`, więc nie tworzymy dodatkowej transakcji
otwarcia konta. Te dane służą wyłącznie do testowania odczytu historii,
nie zachowania operacji bankowych.

## 2. Utwórz test integracyjny

Utwórz:
`src\test\groovy\com\delta\bank\TransactionHistoryBoundariesSpec.groovy`

```groovy
package com.delta.bank

import com.delta.bank.application.service.TransactionHistoryService
import com.delta.bank.domain.TransactionType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import spock.lang.Unroll

import java.sql.Timestamp
import java.time.LocalDateTime

class TransactionHistoryBoundariesSpec extends BaseIntegrationSpec {

    private static final String ACCOUNT = "PLN-5601"
    private static final String OTHER = "PLN-5602"
    private static final String LOWER_DATE = "2025-01-01T10:00:00"
    private static final String UPPER_DATE = "2025-01-01T12:00:00"

    @Autowired
    TransactionHistoryService historyService

    def setup() {
        insertTransaction(ACCOUNT, "DEPOSIT", "49.99", "before",
                "2025-01-01T09:59:59")
        insertTransaction(ACCOUNT, "DEPOSIT", "50.00", "lower",
                LOWER_DATE)
        insertTransaction(ACCOUNT, "DEPOSIT", "100.00", "middle",
                "2025-01-01T11:00:00")
        insertTransaction(ACCOUNT, "DEPOSIT", "150.00", "upper",
                UPPER_DATE)
        insertTransaction(ACCOUNT, "DEPOSIT", "150.01", "after",
                "2025-01-01T12:00:01")
        insertTransaction(ACCOUNT, "WITHDRAW", "100.00", "withdrawal",
                "2025-01-01T11:00:00")
        insertTransaction(OTHER, "DEPOSIT", "100.00", "other-account",
                "2025-01-01T11:00:00")
    }

    private void insertTransaction(String account, String type, String amount,
                                   String description, String date) {
        def timestamp = Timestamp.valueOf(LocalDateTime.parse(date))
        jdbcTemplate.update(
                """insert into bank_transactions
                   (account_number, type, amount, currency, description,
                    status, created_at, updated_at)
                   values (?, ?, ?, ?, ?, ?, ?, ?)""",
                account, type, new BigDecimal(amount), "PLN", description,
                "POSTED", timestamp, timestamp)
    }

    @Unroll
    def "date bounds from=#from to=#to include precisely the expected rows"() {
        when:
        def result = historyService.getTransactions(
                ACCOUNT, PageRequest.of(0, 20), TransactionType.DEPOSIT,
                from, to, null, null)

        then:
        result.totalElements == expected.size()
        result.content*.description.toSet() == expected.toSet()

        where:
        from       | to         | expected
        LOWER_DATE | null       | ["lower", "middle", "upper", "after"]
        null       | UPPER_DATE | ["before", "lower", "middle", "upper"]
        LOWER_DATE | UPPER_DATE | ["lower", "middle", "upper"]
        LOWER_DATE | LOWER_DATE | ["lower"]
    }

    @Unroll
    def "amount bounds min=#min max=#max include precisely the expected rows"() {
        when:
        def result = historyService.getTransactions(
                ACCOUNT, PageRequest.of(0, 20), TransactionType.DEPOSIT,
                null, null, min, max)

        then:
        result.totalElements == expected.size()
        result.content*.description.toSet() == expected.toSet()

        where:
        min     | max      | expected
        "50.00" | null     | ["lower", "middle", "upper", "after"]
        null    | "150.00" | ["before", "lower", "middle", "upper"]
        "50.00" | "150.00" | ["lower", "middle", "upper"]
        "50.00" | "50.00"  | ["lower"]
    }

    def "combined filters use AND and never include a different account"() {
        when:
        def result = historyService.getTransactions(
                ACCOUNT, PageRequest.of(0, 20), TransactionType.DEPOSIT,
                LOWER_DATE, UPPER_DATE, "50.00", "150.00")

        then:
        result.totalElements == 3
        result.content*.description.toSet() == ["lower", "middle", "upper"].toSet()
        result.content.every { it.accountNumber == ACCOUNT }
        result.content.every { it.type == TransactionType.DEPOSIT }
    }

    def "pagination reports total filtered rows and has no duplicates across pages"() {
        given:
        def sort = Sort.by(Sort.Direction.ASC, "createdAt", "id")

        when:
        def first = historyService.getTransactions(
                ACCOUNT, PageRequest.of(0, 2, sort), null,
                LOWER_DATE, UPPER_DATE, null, null)
        def second = historyService.getTransactions(
                ACCOUNT, PageRequest.of(1, 2, sort), null,
                LOWER_DATE, UPPER_DATE, null, null)

        then:
        first.totalElements == 4
        second.totalElements == 4
        first.totalPages == 2
        first.content.size() == 2
        second.content.size() == 2
        (first.content*.description + second.content*.description).toSet() ==
                ["lower", "middle", "withdrawal", "upper"].toSet()
        (first.content*.id + second.content*.id).toSet().size() == 4
    }
}
```

`BaseIntegrationSpec.setup()` czyści dane przed każdym testem; potem
`setup()` tej klasy dodaje powyższe wiersze. Nie dodawaj `@Transactional`
do specyfikacji. Test nie korzysta z mocka repozytorium: wykonuje zapytania
przez serwis, `Specification`, Hibernate i PostgreSQL.

Spock uruchamia wiersze tabeli `where:` jako osobne przypadki.
Porównanie zbiorów nazw sprawdza **które** wiersze wróciły; dodatkowo
`totalElements` sprawdza liczbę rekordów. Zwróć uwagę, że `totalElements`
to liczba wszystkich wyników po filtracji, a nie liczba elementów bieżącej
strony `content`.

W teście paginacji `createdAt` ma remis dla `middle` i `withdrawal`;
drugim kluczem jest unikalne `id`. Dzięki temu kolejność jest jednoznaczna
dla niezmienionego zestawu danych. Sam tie-breaker nie zapobiega zmianom
stron, jeżeli dane są modyfikowane pomiędzy zapytaniami.

## 3. Uruchom test

**Uwaga:** `BaseIntegrationSpec` wykonuje `TRUNCATE` tabel `bank_transactions`
i `bank_accounts` w bazie `delta_test` na porcie `5433`. Używaj wyłącznie
dedykowanej bazy testowej i nie uruchamiaj testów czyszczących tę samą bazę
równolegle.

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionHistoryBoundariesSpec"
```

Porównaj wynik z wcześniejszym testem:

```powershell
.\gradlew.bat test --tests "com.delta.bank.TransactionHistorySpecificationsSpec" --tests "com.delta.bank.TransactionHistoryPaginationSpec"
```

## 4. Eksperyment: sprawdź siłę testu

1. Tymczasowo usuń w `AccountTransactionSpecifications.forHistory(...)`
   warunek `from`. Uruchom nowy test i zobacz, które przypadki wykrywają błąd.
2. Przywróć go, a następnie tymczasowo zamień `greaterThanOrEqualTo` dla
   daty na `greaterThan`. Sprawdź, co dzieje się z wierszem `lower`.
3. Przywróć warunek i tymczasowo usuń filtr `accountNumber`. Sprawdź, czy
   w wynikach pojawia się `other-account`.
4. Po każdym eksperymencie przywróć oryginalną implementację i ponownie
   uruchom testy. Nie pozostawiaj celowo uszkodzonej specyfikacji.

## Pytania kontrolne

1. Dlaczego zakres obejmujący wszystkie dane nie dowodzi działania filtra?
2. Po co testować osobno dolną i górną granicę?
3. Czym różnią się `totalElements` i `content.size()`?
4. Dlaczego bezpośredni zapis danych przez JDBC jest przydatny w tym teście,
   ale nie zastępuje testu `deposit(...)`?
5. Czy sortowanie po `createdAt` bez `id` jednoznacznie ustala kolejność
   dla dwóch wpisów z tą samą datą?
6. Dlaczego w teście łączonym potrzebne są również rekordy innego konta
   oraz innego typu?

## Do zapamiętania

- Dobre testy graniczne zawierają dane na granicy i poza nią.
- Testuj każdą opcjonalną granicę samodzielnie oraz w połączeniu z innymi.
- Na prawdziwej bazie sprawdzasz także mapowanie i wykonanie zapytania JPA.
- Stabilne sortowanie rozstrzyga remisy, ale nie jest migawką danych.
