# Lab 62 — Spring Data JPA: paginacja kursorowa (keyset)

## Dlaczego ten temat?

Endpoint historii z Laba 53 używa paginacji offsetowej: `page` i `size`.
Jest prosta i pozwala przejść do dowolnej strony, ale dla dużego `page`
baza może nadal przejść przez wiele wcześniejszych wierszy.

W tym labie dodasz **osobny** endpoint z paginacją kursorową. Kolejna
strona zaczyna się po ostatniej transakcji poprzedniej strony, wskazanej
przez `createdAt` i `id`. Nie usuwaj ani nie zmieniaj istniejącego endpointu
offsetowego — oba rozwiązania mają inne zastosowania.

Wersja ćwiczenia obsługuje konto i stałe sortowanie malejące
`createdAt DESC, id DESC`. Filtry typu, kwoty i dat z endpointu offsetowego
nie są częścią nowego endpointu. Nie zmieniaj migracji ani zależności.

**Wymagania:** wykonane Laby 53, 56 i 57; testy integracyjne korzystają
z dedykowanej bazy PostgreSQL `delta_test` na porcie `5433`.

## 1. Ustal kontrakt nowego endpointu

Dodaj:

```text
GET /accounts/{number}/transactions/cursor?size=20
GET /accounts/{number}/transactions/cursor?size=20&cursorCreatedAt=2025-01-01T10:00:00&cursorId=42
```

Zasady:

- pierwsze żądanie nie ma parametrów kursora;
- następne żądanie przekazuje oba pola `cursorCreatedAt` i `cursorId`
  zwrócone jako `nextCursor` poprzedniej odpowiedzi;
- podanie tylko jednego pola kursora zwraca HTTP 400 `INVALID_REQUEST`;
- `size` mieści się w zakresie `1..100`;
- kolejność jest zawsze `createdAt DESC, id DESC`; klient nie wybiera sortowania;
- odpowiedź zawiera maksymalnie `size` transakcji;
- `hasNext` informuje, czy istnieje kolejna strona;
- gdy `hasNext` jest `false`, `nextCursor` ma wartość `null`.

Przykładowa odpowiedź:

```json
{
  "content": [
    {
      "id": 42,
      "accountNumber": "PLN-1",
      "type": "DEPOSIT"
    }
  ],
  "hasNext": true,
  "nextCursor": {
    "createdAt": "2025-01-01T10:00:00",
    "id": 42
  }
}
```

Powyższy JSON pokazuje tylko wybrane pola elementu `content`; zachowaj
pełny istniejący `TransactionResponse`.

## 2. Dodaj DTO odpowiedzi i kursora

Utwórz `TransactionCursor` w pakiecie
`com.delta.bank.api.dto`:

```java
package com.delta.bank.api.dto;

import java.time.LocalDateTime;

public record TransactionCursor(LocalDateTime createdAt, Long id) {}
```

Utwórz `TransactionCursorPageResponse` w tym samym pakiecie:

```java
package com.delta.bank.api.dto;

import java.util.List;

public record TransactionCursorPageResponse(
        List<TransactionResponse> content,
        boolean hasNext,
        TransactionCursor nextCursor
) {}
```

Nie zwracaj encji JPA bezpośrednio. Użyj tego samego zestawu pól i mapowania,
co w istniejącym endpointzie `TransactionController.getTransactions(...)`.

## 3. Dodaj zapytania do repozytorium

W `AccountTransactionRepository.java` dodaj:

```java
List<AccountTransactionEntity>
findByAccountNumberOrderByCreatedAtDescIdDesc(
        String accountNumber, Pageable pageable);
```

Dodaj także jawne zapytanie JPQL dla strony następującej po kursorze:

```java
@Query("""
       select tx
       from AccountTransactionEntity tx
       where tx.accountNumber = :accountNumber
         and (
              tx.createdAt < :cursorCreatedAt
              or (tx.createdAt = :cursorCreatedAt and tx.id < :cursorId)
         )
       order by tx.createdAt desc, tx.id desc
       """)
List<AccountTransactionEntity> findAfterCursor(
        @Param("accountNumber") String accountNumber,
        @Param("cursorCreatedAt") LocalDateTime cursorCreatedAt,
        @Param("cursorId") Long cursorId,
        Pageable pageable);
```

Dodaj brakujące importy `Query`, `Param`, `List` i istniejące typy.
Sprawdź, że nazwa encji w JPQL to `AccountTransactionEntity`, a nazwy
właściwości to `accountNumber`, `createdAt` i `id` — nie nazwy kolumn SQL.

Warunek kursora to porządek leksykograficzny:

```text
createdAt < cursor.createdAt
OR
(createdAt = cursor.createdAt AND id < cursor.id)
```

Jest konieczny, bo kilka transakcji może mieć taki sam `createdAt`.
Samo `createdAt < ...` zgubiłoby rekordy z takim samym czasem co ostatni
wiersz poprzedniej strony. `id` jest unikalnym tie-breakerem.

`Pageable` w tych metodach służy wyłącznie do limitu wyników. Używaj
`PageRequest.of(0, size + 1)` bez sortowania w `Pageable`: kolejność jest
zdefiniowana jawnie w nazwie metody lub JPQL. Pobieranie jednego dodatkowego
wiersza pozwala ustalić `hasNext` bez osobnego `COUNT(*)`.

## 4. Dodaj logikę serwisu

W `TransactionHistoryService` dodaj metodę o sygnaturze:

```java
public TransactionCursorPageResponse getTransactionsAfterCursor(
        String accountNumber,
        int size,
        String cursorCreatedAt,
        String cursorId)
```

Zaimplementuj następujące kroki:

1. Odrzuć `size < 1` i `size > 100` przez `IllegalArgumentException`.
   Istniejący handler powinien zwrócić HTTP 400 `INVALID_REQUEST`.
2. Wymagaj, by oba pola kursora były podane razem albo oba były pominięte.
3. Gdy kursor istnieje, sparsuj datę przez istniejącą metodę
   `parseDateTime(cursorCreatedAt, "cursorCreatedAt")`. Sparsuj `cursorId`
   jako `Long`; obsłuż `NumberFormatException` kontrolowanym
   `IllegalArgumentException`, bez zwracania surowego wyjątku klientowi.
   Odrzuć identyfikator mniejszy lub równy zero.
4. Pobierz `size + 1` wyników:
   - bez kursora: `findByAccountNumberOrderByCreatedAtDescIdDesc(...)`;
   - z kursorem: `findAfterCursor(...)`.
5. `hasNext` jest prawdziwe, gdy pobrano więcej niż `size` wierszy.
   Jeśli tak, usuń z listy ostatni, dodatkowy wiersz.
6. Mapuj pozostałe encje na `TransactionResponse`.
7. Jeśli lista po obcięciu nie jest pusta, utwórz `nextCursor` z
   `createdAt` i `id` **ostatniej zwróconej transakcji**. Jeśli jest pusta,
   ustaw `nextCursor` na `null`.

Nie obliczaj kursora z dodatkowego, niewidocznego wiersza — klient przekazuje
kursor po ostatnim elemencie, który rzeczywiście otrzymał. Dla pustej strony
nie twórz kursora.

Utrzymuj istniejący `getTransactions(...)` i `getSummary(...)` bez zmian.
Możesz wydzielić prywatną metodę mapującą encję na `TransactionResponse`,
jeśli dzięki temu mapowanie nie będzie skopiowane. Jeśli ją wydzielisz,
zastosuj ją spójnie do starego i nowego endpointu.

## 5. Dodaj endpoint

W `TransactionController.java` dodaj metodę `GET` pod ścieżką:

```text
/{number}/transactions/cursor
```

Przyjmij `size` z domyślną wartością `20`, `cursorCreatedAt` i `cursorId`
jako opcjonalne parametry tekstowe. Deleguj do
`service.getTransactionsAfterCursor(...)` i zwróć nowy DTO.

Nie wywołuj `TransactionPageRequestFactory` dla nowego endpointu: nie ma
numeru strony ani sortowania od klienta. Pamiętaj, że bardziej szczegółowa
ścieżka `/transactions/cursor` powinna zostać prawidłowo rozpoznana obok
istniejącej `/transactions`.

## 6. Dodaj testy integracyjne

Utwórz `TransactionHistoryCursorSpec.groovy` w pakiecie
`com.delta.bank`, dziedzicząc po `BaseIntegrationSpec`.

Przygotuj dla jednego konta co najmniej pięć wpisów ze znanymi wartościami
`createdAt`; co najmniej trzy z nich muszą mieć **identyczny** czas. Użyj
bezpośredniego `JdbcTemplate` do ustawienia czasu i `id` pozostaw bazie.
Utwórz też rekord dla drugiego konta w tym samym czasie. Nie dodawaj
`@Transactional`: klasa bazowa czyści tabele przed każdym testem.

Przez `MockMvc` sprawdź co najmniej:

1. Pierwsze żądanie `size=2` zwraca dwa elementy, `hasNext=true` i kursor
   zgodny z ostatnim elementem odpowiedzi.
2. Przekazanie otrzymanego kursora do kolejnego żądania zwraca następne
   elementy, bez duplikatów i bez pominięcia rekordów o takim samym czasie.
3. Przejście kolejno przez wszystkie strony zwraca każdy pasujący `id`
   dokładnie raz i tylko dla wskazanego konta.
4. Ostatnia strona zwraca `hasNext=false`; `nextCursor` jest `null`.
5. Pusta pierwsza strona zwraca pustą listę, `hasNext=false` i kursor `null`.
6. `size=0`, `size=101`, sam `cursorCreatedAt`, sam `cursorId`,
   niepoprawna data, nienumeryczne ID, `id=0` oraz `id` ujemne zwracają
   HTTP 400 i `errorCode=INVALID_REQUEST`.

Asercje powinny sprawdzać treść odpowiedzi JSON i kolejność `id`, nie tylko
liczbę elementów. W teście kolejnych stron przekaż klientowi kursory
zwrócone przez poprzednie odpowiedzi — nie wyliczaj ich niezależnie w teście.

## 7. Sprawdź endpoint offsetowy i uruchom test

Testy paginacji offsetowej z Laba 53 powinny nadal przechodzić bez zmiany
zachowania. Uruchom:

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionHistoryCursorSpec" --tests "com.delta.bank.TransactionHistoryPaginationSpec"
```

`BaseIntegrationSpec` czyści tabele w `delta_test` na porcie `5433`.
Używaj wyłącznie dedykowanej bazy testowej i nie uruchamiaj testów
czyszczących ją równolegle.

## 8. Porównaj plany zapytań

Zbadaj przez `EXPLAIN (ANALYZE, BUFFERS)` odpowiadające sobie zapytania:

- offset: filtr konta, `ORDER BY created_at DESC, id DESC`,
  `LIMIT 20 OFFSET 10000`;
- keyset: ten sam filtr i sortowanie, warunek kursora z ostatnim
  `createdAt` i `id`, `LIMIT 20`.

Użyj reprezentatywnej liczby danych i aktualnych statystyk. Testowa baza
po testach jest mała, więc wynik nie musi pokazywać żadnej przewagi.
Nie zmieniaj indeksu i nie deklaruj optymalizacji wyłącznie na podstawie
teoretycznego oczekiwania.

## Ograniczenia i pytania kontrolne

Keyset pagination dobrze nadaje się do sekwencyjnego przeglądania, ale
nie pozwala tanio przejść bezpośrednio do dowolnej strony numer 500.
Nowe rekordy dodane przed kursorem w porządku malejącym zwykle nie przesuwają
już pobranych stron, ale modyfikacje/usunięcia rekordów oraz zmiana sortowania
mają swoje konsekwencje. Kursor nie jest migawką ani autoryzacją; endpoint
nadal musi zawsze filtrować po koncie z URL.

1. Dlaczego kursor potrzebuje zarówno daty, jak i `id`?
2. Co zepsułoby samo `createdAt < cursorCreatedAt` przy remisie?
3. Dlaczego pobieramy `size + 1` zamiast osobno liczyć wszystkie wyniki?
4. Dlaczego używamy strony zero i stałego sortowania w `Pageable`?
5. Kiedy paginacja offsetowa jest wygodniejsza niż kursorowa?
6. Czy nieprzezroczysty lub podpisany kursor jest konieczny dla poprawności?
   Co zmieniłoby podpisywanie kursora?
7. Dlaczego kursor od klienta nie może zastąpić autoryzacji do konta?

## Do zapamiętania

- Keyset pagination używa wartości ostatniego wiersza do znalezienia kolejnych.
- Sortowanie musi być deterministyczne i zakończone unikalnym tie-breakerem.
- Pobranie `size + 1` pozwala wyznaczyć `hasNext` bez `COUNT`.
- Kursor i offset odpowiadają na różne potrzeby; nie usuwaj działającego API
  offsetowego bez osobnej decyzji o kontrakcie.
