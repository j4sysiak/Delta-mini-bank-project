# Lab 53 — Spring Boot: bezpieczna paginacja i sortowanie historii

## Dlaczego ten temat?

Endpoint `GET /accounts/{number}/transactions` przyjmuje `page`, `size`,
`sortBy` i `direction`, a potem przekazuje je bezpośrednio do
`PageRequest.of(...)` i `Sort.by(...)`. Warto ustalić kontrakt API:
ograniczyć rozmiar strony, odrzucić nieobsługiwane pola sortowania
i zapewnić stabilną kolejność wyników.

W tym labie dodasz walidację parametrów paginacji w jednym miejscu.
Nie zmieniasz zapytań historii ani kodu repozytorium.

Projekt pozostaje na Java 21, Spring Boot 3.4.5, Groovy dostarczanym
przez `localGroovy()` i Spock 2.3 dla Groovy 3.0. Nie zmieniaj wersji
zależności ani Gradle.

## 1. Ustal kontrakt endpointu

Przyjmij następujące reguły:

- `page` jest indeksowane od zera i musi być nieujemne,
- `size` musi należeć do zakresu `1..100`,
- `sortBy` może być jednym z pól: `createdAt`, `amount`, `type`,
  `status` lub `id`,
- `direction` może być `ASC` albo `DESC`,
- sortowanie po polu innym niż `id` dostaje dodatkowy klucz `id`
  w tym samym kierunku, aby rozstrzygać remisy.

Lista pól sortowania to **kontrakt API**, nie nazwy dowolnych kolumn SQL.
Spring Data sortuje po właściwościach encji `AccountTransactionEntity`;
nie przyjmuj nazwy pola od klienta bez allowlisty.

## 2. Dodaj fabrykę `Pageable`

Utwórz plik:
`src\main\java\com\delta\bank\api\controller\TransactionPageRequestFactory.java`

```java
package com.delta.bank.api.controller;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.Set;

public final class TransactionPageRequestFactory {

    private static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> ALLOWED_SORT_FIELDS =
            Set.of("createdAt", "amount", "type", "status", "id");

    private TransactionPageRequestFactory() {}

    public static Pageable create(int page, int size, String sortBy, String direction) {
        if (page < 0) {
            throw new IllegalArgumentException("page must be zero or greater");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and 100");
        }
        if (sortBy == null || !ALLOWED_SORT_FIELDS.contains(sortBy)) {
            throw new IllegalArgumentException("unsupported sortBy field");
        }
        if (direction == null || direction.isBlank()) {
            throw new IllegalArgumentException("direction is required");
        }

        Sort.Direction sortDirection = Sort.Direction.fromString(direction);
        Sort sort = Sort.by(sortDirection, sortBy);
        if (!"id".equals(sortBy)) {
            sort = sort.and(Sort.by(sortDirection, "id"));
        }

        return PageRequest.of(page, size, sort);
    }
}
```

`Sort.Direction.fromString(...)` odrzuci inne wartości niż `ASC`/`DESC`.
W `GlobalExceptionHandler` istnieje już obsługa `IllegalArgumentException`
jako HTTP 400 z kodem `INVALID_REQUEST`.

## 3. Użyj fabryki w `TransactionController`

W `TransactionController.java` usuń import `PageRequest` oraz `Sort`.
Zastąp:

```java
Sort.Direction sortDirection = Sort.Direction.fromString(direction);
```

i:

```java
PageRequest.of(page, size, Sort.by(sortDirection, sortBy))
```

jednym wywołaniem fabryki:

```java
TransactionPageRequestFactory.create(page, size, sortBy, direction)
```

Początek delegacji do serwisu powinien wyglądać tak:

```java
return service.getTransactions(
                number,
                TransactionPageRequestFactory.create(page, size, sortBy, direction),
                type != null ? TransactionType.valueOf(type.toUpperCase()) : null,
                from,
                to,
                minAmount,
                maxAmount)
        .map(tx -> new TransactionResponse(
                tx.getId(),
                tx.getAccountNumber(),
                tx.getType(),
                tx.getAmount(),
                tx.getCurrency(),
                tx.getDescription(),
                tx.getTransferRequestId(),
                tx.getStatus(),
                tx.getCreatedAt(),
                tx.getUpdatedAt()));
```

Pozostałe parametry i mapowanie odpowiedzi zachowaj zgodnie z obecną
implementacją.

## 4. Test jednostkowy fabryki

Utwórz:
`src\test\groovy\com\delta\bank\api\controller\TransactionPageRequestFactorySpec.groovy`

```groovy
package com.delta.bank.api.controller

import org.springframework.data.domain.Sort
import spock.lang.Specification
import spock.lang.Unroll

class TransactionPageRequestFactorySpec extends Specification {

    def "creates a page with requested sorting and stable id tie-breaker"() {
        when:
        def pageable = TransactionPageRequestFactory.create(2, 25, "amount", "DESC")

        then:
        pageable.pageNumber == 2
        pageable.pageSize == 25
        pageable.sort.getOrderFor("amount").direction == Sort.Direction.DESC
        pageable.sort.getOrderFor("id").direction == Sort.Direction.DESC
    }

    def "does not add a duplicate tie-breaker when sorting by id"() {
        when:
        def pageable = TransactionPageRequestFactory.create(0, 10, "id", "ASC")

        then:
        pageable.sort.toList()*.property == ["id"]
    }

    @Unroll
    def "rejects invalid pagination: page=#page size=#size sortBy=#sortBy direction=#direction"() {
        when:
        TransactionPageRequestFactory.create(page, size, sortBy, direction)

        then:
        thrown(IllegalArgumentException)

        where:
        page | size | sortBy      | direction
        -1   | 10   | "createdAt" | "DESC"
        0    | 0    | "createdAt" | "DESC"
        0    | 101  | "createdAt" | "DESC"
        0    | 10   | "owner"     | "DESC"
        0    | 10   | "amount"    | "SIDEWAYS"
    }
}
```

## 5. Test kontraktu HTTP bez PostgreSQL

Utwórz:
`src\test\groovy\com\delta\bank\api\controller\TransactionControllerPaginationSpec.groovy`

```groovy
package com.delta.bank.api.controller

import com.delta.bank.application.service.TransactionHistoryService
import org.spockframework.spring.SpringBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.web.servlet.MockMvc
import spock.lang.Specification
import spock.lang.Unroll

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(controllers = TransactionController)
@ContextConfiguration(classes = [TransactionController, GlobalExceptionHandler])
class TransactionControllerPaginationSpec extends Specification {

    @Autowired
    MockMvc mockMvc

    @SpringBean
    TransactionHistoryService service = Mock()

    @Unroll
    def "invalid pagination query returns 400 without calling service: #query"() {
        when:
        def response = mockMvc.perform(get("/accounts/PLN-1/transactions?${query}"))

        then:
        0 * service._
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))

        where:
        query << [
                "page=-1",
                "size=0",
                "size=101",
                "sortBy=owner",
                "direction=SIDEWAYS"
        ]
    }
}
```

Ten test wycinka MVC potwierdza, że walidacja dzieje się przed wywołaniem
serwisu i wyjątek jest mapowany na odpowiedź HTTP. Nie uruchamia JPA
ani PostgreSQL. Jeżeli w Twojej wersji Gradle/Spock użycie
`@ContextConfiguration` razem z `@WebMvcTest` powoduje problem
z konfiguracją kontekstu, porównaj je z działającą specyfikacją MVC
z Laba 47 — nie dodawaj `DeltaApplication`, bo włączyłoby konfigurację
JPA do testu webowego.

## Uruchomienie

Testy jednostkowy i webowy:

```powershell
.\gradlew.bat test --tests "com.delta.bank.api.controller.TransactionPageRequestFactorySpec" --tests "com.delta.bank.api.controller.TransactionControllerPaginationSpec"
```

Następnie uruchom istniejący test integracyjny paginacji na PostgreSQL,
aby potwierdzić, że prawidłowe żądanie nadal działa:

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionHistoryPaginationSpec"
```

W Git Bash użyj `./gradlew` zamiast `.\gradlew.bat`.
Test integracyjny bazuje na `BaseIntegrationSpec` i czyści tabele
w `delta_test` na porcie `5433`; nie kieruj go na inną bazę.

## Eksperymenty

1. Zmień `MAX_PAGE_SIZE` na 50 i dostosuj testy graniczne: 50 powinno
   przejść, 51 powinno zostać odrzucone.
2. Dodaj `description` do allowlisty i sprawdź, czy właściwość encji
   faktycznie istnieje.
3. Sortuj po `createdAt` rosnąco i utwórz kilka wpisów w tym samym
   czasie. Sprawdź, że `id` daje stabilną kolejność.
4. Wyślij `page=abc` lub `size=abc`. To błąd konwersji parametru Spring
   MVC, a nie walidacji fabryki. Zbadaj status i format błędu.
5. Zastanów się, czy klient powinien móc sortować po każdym polu encji,
   czy tylko po jawnie wspieranych polach API.

## Jak o tym opowiedzieć

Paginacja ogranicza rozmiar odpowiedzi i koszt odczytu. Limit `size`
chroni serwer przed żądaniem zwrócenia nieograniczonej liczby rekordów.
Allowlista sortowania stabilizuje kontrakt API i nie ujawnia przypadkowo
wewnętrznych właściwości encji.

Sortowanie po nieunikalnym polu, takim jak `createdAt`, nie gwarantuje
deterministycznej kolejności przy identycznych wartościach. Dodatkowy
klucz unikalny (`id`) rozstrzyga remisy. To ważne dla kolejnych stron:
bez stabilnego sortowania rekord może przeskoczyć między stronami.

Paginacja offsetowa (`page`/`size`) jest prosta, ale dla bardzo dużych
offsetów może być kosztowna. Wysokoskalowe API może wymagać paginacji
kursorowej/keysetowej.

## Pytania kontrolne

1. Dlaczego ograniczamy maksymalny `size`, a nie tylko wymagamy liczby dodatniej?
2. Dlaczego allowlista sortowania jest lepsza niż przekazanie dowolnej nazwy pola?
3. Po co dodać `id` jako drugi klucz sortowania?
4. Czym paginacja offsetowa różni się od keysetowej?
5. Które błędy są walidowane w fabryce, a które powstają podczas konwersji parametrów HTTP?

## Do zapamiętania

- Waliduj `page`, `size`, kierunek i pole sortowania na granicy API.
- Ustal limit maksymalnej wielkości strony.
- Dodaj unikalny tie-breaker, by sortowanie było stabilne.
- Test MVC sprawdza kontrakt HTTP; istniejący test integracyjny nadal sprawdza realne zapytanie do PostgreSQL.
