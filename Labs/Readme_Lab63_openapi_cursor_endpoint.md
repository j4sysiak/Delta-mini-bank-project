# Lab 63 — OpenAPI: dokumentacja endpointu kursorowego

## Dlaczego ten temat?

W Labie 62 utworzyłeś endpoint historii z paginacją kursorową:


```text
GET /accounts/{number}/transactions/cursor
```

Klient musi wiedzieć, jak odczytać `nextCursor`, jak przekazać go w kolejnym
żądaniu i co oznacza `hasNext`. Te informacje istnieją dziś w kodzie i testach,
ale powinny być też widoczne w dokumentacji API.

W tym labie opiszesz endpoint przy pomocy adnotacji OpenAPI, a następnie
sprawdzisz wygenerowany dokument testem Spocka. Nie zmieniaj zachowania
serwisu, zapytań ani formatu odpowiedzi.

**Wymagania:** wykonany Lab 62. Projekt ma już zależność
`springdoc-openapi-starter-webmvc-ui`; nie dodawaj nowej zależności.

## 1. OpenAPI a Swagger UI

**OpenAPI** to dokument opisujący API — między innymi ścieżki, parametry
i schematy odpowiedzi. W tym projekcie jest dostępny jako JSON:

```text
http://localhost:8080/v3/api-docs
```

**Swagger UI** to graficzny interfejs korzystający z tego dokumentu:

```text
http://localhost:8080/swagger-ui/index.html
```

Projekt już korzysta z adnotacji `@Tag` i `@Operation` w
`BankAccountController`. Teraz zastosujesz je do historii transakcji.

## 2. Dodaj opis operacji i parametrów

Otwórz:
`src\main\java\com\delta\bank\api\controller\TransactionController.java`

Dodaj importy:

```java
import com.delta.bank.api.exception.ErrorResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
```

Nad `@RestController` dodaj:

```java
@Tag(name = "Transaction history")
```

Nad istniejącym `@GetMapping("/{number}/transactions/cursor")` dodaj:

```java
@Operation(
        summary = "Get transaction history using a cursor",
        description = "Returns transactions ordered by createdAt descending and id descending. "
                + "For the next page, send both cursorCreatedAt and cursorId "
                + "from the previous response's nextCursor. "
                + "When hasNext is false, nextCursor is null."
)
@ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "A page of transactions",
                content = @Content(
                        mediaType = "application/json",
                        schema = @Schema(implementation = TransactionCursorPageResponse.class)
                )
        ),
        @ApiResponse(
                responseCode = "400",
                description = "Invalid size or cursor parameters",
                content = @Content(
                        mediaType = "application/json",
                        schema = @Schema(implementation = ErrorResponse.class)
                )
        )
})
```

Następnie dodaj `@Parameter` do parametrów tej metody. Sygnatura po zmianie
powinna wyglądać tak; **ciało metody pozostaw bez zmian**:

```java
public TransactionCursorPageResponse getTransactionsAfterCursor(
        @Parameter(description = "Account number", example = "PLN-1")
        @PathVariable String number,

        @Parameter(
                description = "Maximum number of returned transactions",
                schema = @Schema(minimum = "1", maximum = "100")
        )
        @RequestParam(defaultValue = "20") int size,

        @Parameter(
                description = "Timestamp from nextCursor; provide together with cursorId",
                example = "2025-01-01T10:00:00"
        )
        @RequestParam(required = false) String cursorCreatedAt,

        @Parameter(
                description = "Positive id from nextCursor; provide together with cursorCreatedAt",
                example = "42"
        )
        @RequestParam(required = false) String cursorId) {
    // Istniejące ciało metody pozostaje bez zmian.
}
```

Nie zamieniaj ciała na komentarz — powyższy fragment pokazuje miejsce
adnotacji. Domyślna wartość `size` nadal pochodzi z `@RequestParam`.
Oba parametry kursora są opcjonalne dla pierwszej strony, ale jeśli klient
podaje jeden z nich, musi podać także drugi. Opisz tę zależność tekstem:
same adnotacje `required = false` nie wyrażają reguły „oba albo żaden”.

`@Schema(minimum = ..., maximum = ...)` opisuje kontrakt; **nie zastępuje
walidacji** z serwisu. Jeśli zmienisz limit w kodzie, zaktualizuj dokumentację
i test.

## 3. Opisz odpowiedź kursorową

W pliku:
`src\main\java\com\delta\bank\api\dto\TransactionCursorPageResponse.java`
dodaj import:

```java
import io.swagger.v3.oas.annotations.media.Schema;
```

Dodaj opisy do istniejących komponentów rekordu:

```java
public record TransactionCursorPageResponse(
        @Schema(description = "Transactions on this page")
        List<TransactionResponse> content,

        @Schema(description = "True when another page can be requested")
        boolean hasNext,

        @Schema(
                description = "Cursor for the next page; null when hasNext is false",
                nullable = true
        )
        TransactionCursor nextCursor
) {}
```

W `TransactionCursor.java` dodaj ten sam import i opisz elementy kursora:

```java
public record TransactionCursor(
        @Schema(description = "Time of the last returned transaction",
                example = "2025-01-01T10:00:00")
        LocalDateTime createdAt,

        @Schema(description = "Id of the last returned transaction",
                example = "42", minimum = "1")
        Long id
) {}
```

Zachowaj istniejące pakiety i pozostałe importy. Te adnotacje opisują model,
ale nie zmieniają serializacji JSON ani wartości zwracanych przez aplikację.
Kursor w tym projekcie nie jest podpisany ani zaszyfrowany i sam w sobie nie
jest mechanizmem autoryzacji.

## 4. Przetestuj wygenerowany dokument

Utwórz:
`src\test\groovy\com\delta\bank\TransactionOpenApiSpec.groovy`

Ten test używa pełnego kontekstu aplikacji, podobnie jak istniejący
`SmokeSpec`. Dzięki temu sprawdza rzeczywisty dokument udostępniany przez
springdoc:

```groovy
package com.delta.bank

import com.delta.bank.bootstrap.DeltaApplication
import groovy.json.JsonSlurper
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        classes = DeltaApplication
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TransactionOpenApiSpec extends BaseIntegrationSpec {

    @Autowired
    MockMvc mockMvc

    def "OpenAPI documents the cursor endpoint"() {
        when:
        def result = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn()

        def document = new JsonSlurper().parseText(
                result.response.contentAsString)
        def operation = document.paths[
                "/accounts/{number}/transactions/cursor"]["get"]
        def parameters = operation.parameters.collectEntries {
            [(it.name): it]
        }

        then:
        operation.summary == "Get transaction history using a cursor"
        operation.tags.contains("Transaction history")
        ["number", "size", "cursorCreatedAt", "cursorId"].every {
            parameters.containsKey(it)
        }
        parameters.number["in"] == "path"
        parameters.number.required == true
        parameters.size.schema.minimum.toString() == "1"
        parameters.size.schema.maximum.toString() == "100"
        parameters.size.schema["default"].toString() == "20"
        parameters.cursorCreatedAt.required != true
        parameters.cursorId.required != true
        operation.description.contains("both cursorCreatedAt and cursorId")
        operation.description.contains("nextCursor is null")
        operation.responses["200"].content["application/json"].schema['$ref']
                .endsWith("/TransactionCursorPageResponse")
        operation.responses["400"].content["application/json"].schema['$ref']
                .endsWith("/ErrorResponse")
    }

    def "invalid cursor request really returns the documented error shape"() {
        expect:
        mockMvc.perform(get("/accounts/PLN-1/transactions/cursor")
                .param("size", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.status').value(400))
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))
                .andExpect(jsonPath('$.message').exists())
    }
}
```

Pierwszy test sprawdza **wygenerowany dokument**, a drugi rzeczywistą
odpowiedź HTTP dla błędnego żądania. W Groovy zapis `schema['$ref']` odczytuje
pole OpenAPI o nazwie `$ref`, nie interpoluje zmiennej.

Opis OpenAPI nie gwarantuje sam, że aplikacja przestrzega kontraktu — dlatego
nadal potrzebny jest również istniejący `TransactionHistoryCursorSpec`,
sprawdzający strony, kursor i walidację na danych.

## 5. Uruchom testy

**Uwaga:** oba testy integracyjne korzystają z `BaseIntegrationSpec`, który
przed każdym przypadkiem wykonuje `TRUNCATE` tabel `bank_transactions` i
`bank_accounts` w bazie `delta_test` na porcie `5433`. Używaj wyłącznie
dedykowanej bazy testowej i nie uruchamiaj testów czyszczących te same tabele
równolegle.

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionOpenApiSpec" --tests "com.delta.bank.TransactionHistoryCursorSpec"
```

## 6. Obejrzyj Swagger UI

Uruchom aplikację ze skonfigurowaną bazą i otwórz Swagger UI. Znajdź grupę
`Transaction history` oraz endpoint kursorowy.

1. Sprawdź opisy `size`, `cursorCreatedAt` i `cursorId`.
2. Sprawdź schemat odpowiedzi `200` oraz schemat błędu `400`.
3. Dla konta z danymi pobierz pierwszą stronę. Jeśli `hasNext` jest `true`,
   skopiuj wartości `nextCursor.createdAt` i `nextCursor.id` do kolejnego
   żądania.
4. Wyślij `size=0` i porównaj rzeczywisty błąd z dokumentacją.

Uruchomienie aplikacji może zastosować oczekujące migracje Flyway do
skonfigurowanej bazy. Przed startem sprawdź, z którą bazą się łączysz.

## Eksperymenty

1. Tymczasowo zmień w dokumentacji maksymalny `size` na `50`, nie zmieniając
   walidacji. Uruchom test dokumentacji, po czym przywróć `100`.
2. Porównaj schemat odpowiedzi `200` z faktyczną odpowiedzią endpointu.
   Jak przedstawiona jest lista `content`, a jak `nextCursor`?
3. Zastanów się, jak opisać regułę „oba parametry kursora albo żaden”, gdy
   każdy z nich jest indywidualnie opcjonalny.

## Pytania kontrolne

1. Czym różni się dokument OpenAPI od Swagger UI?
2. Dlaczego adnotacja `@Schema` nie zastępuje walidacji w serwisie?
3. Dlaczego `cursorCreatedAt` i `cursorId` są opcjonalne na pierwszej stronie?
4. Po co testować zarówno `/v3/api-docs`, jak i rzeczywiste zachowanie HTTP?
5. Czy znajomość kursora uprawnia użytkownika do odczytu konta?

## Do zapamiętania

- Dokumentuj parametry, odpowiedzi i ograniczenia istniejącego API.
- OpenAPI opisuje kontrakt; kod i testy muszą go rzeczywiście realizować.
- Zależności między opcjonalnymi parametrami wymagają jasnego opisu.
- Kursor nie zastępuje uwierzytelniania ani autoryzacji.
