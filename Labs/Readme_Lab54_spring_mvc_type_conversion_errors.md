# Lab 54 — Spring MVC: błędy konwersji parametrów i spójna odpowiedź API

## Dlaczego ten temat?

W Labie 53 fabryka `TransactionPageRequestFactory` sprawdza m.in. wartości
`page` i `size`. Co jednak stanie się, gdy klient wyśle `page=abc`?

Spring MVC musi najpierw zamienić tekst z żądania na `int`. Jeśli konwersja
się nie powiedzie, kontroler i fabryka w ogóle nie zostaną wywołane.
Ten błąd powstaje więc wcześniej niż `IllegalArgumentException` obsługiwany
w Twoim `GlobalExceptionHandler`.

W tym labie ujednolicisz odpowiedź dla błędów konwersji parametrów
żądania i sprawdzisz to testem Spocka z `MockMvc`.

**Wymaganie:** wykonany Lab 53. Nie zmieniaj wersji Java 21, Spring Boot,
Groovy, Spocka ani zależności projektu.

## 1. Prześledź drogę żądania

Dla endpointu:

```text
GET /accounts/PLN-1/transactions?page=abc
```

Spring odczytuje parametr tekstowy, próbuje przekonwertować go na argument
`int page` i zgłasza `MethodArgumentTypeMismatchException`. Nie dochodzi
do wykonania `TransactionController.getTransactions(...)`.

Porównaj to z `page=-1`: konwersja na `int` się udaje, ale fabryka z Laba 53
odrzuca wartość jako niepoprawną i zgłasza `IllegalArgumentException`.

## 2. Ustal kontrakt błędu

Dla błędu konwersji parametru zwróć HTTP `400 Bad Request` i istniejący
rekord `ErrorResponse`:

```json
{
  "status": 400,
  "reason": "Bad Request",
  "errorCode": "INVALID_REQUEST",
  "message": "Parameter 'page' has an invalid value"
}
```

Nazwa w komunikacie pochodzi z `ex.getName()`. Nie umieszczaj w odpowiedzi
surowej wartości podanej przez klienta ani szczegółów wyjątku Springa.
Ponieważ handler jest globalny, obejmie też inne argumenty kontrolerów,
dla których Spring zgłosi ten sam wyjątek.

## 3. Dodaj obsługę wyjątku

W pliku:
`src\main\java\com\delta\bank\api\controller\GlobalExceptionHandler.java`
dodaj import:

```java
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
```

Następnie dodaj metodę w klasie:

```java
@ExceptionHandler(MethodArgumentTypeMismatchException.class)
public ResponseEntity<ErrorResponse> handleTypeMismatch(
        MethodArgumentTypeMismatchException ex) {
    return error(
            HttpStatus.BAD_REQUEST,
            "INVALID_REQUEST",
            "Parameter '" + ex.getName() + "' has an invalid value"
    );
}
```

Wykorzystaj istniejącą metodę `error(...)`. Nie usuwaj pozostałych handlerów.
To celowo obsługa konkretnego rodzaju błędu, a nie ogólny
`@ExceptionHandler(Exception.class)`, który mógłby ukrywać błędy aplikacji.

## 4. Dodaj test wycinka MVC

Utwórz:
`src\test\groovy\com\delta\bank\api\controller\TransactionControllerConversionSpec.groovy`

```groovy
package com.delta.bank.api.controller

import com.delta.bank.application.service.TransactionHistoryService
import org.spockframework.spring.SpringBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.web.servlet.MockMvc
import spock.lang.Specification
import spock.lang.Unroll

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(controllers = TransactionController)
@ContextConfiguration(classes = [TransactionController, GlobalExceptionHandler])
class TransactionControllerConversionSpec extends Specification {

    @Autowired
    MockMvc mockMvc

    @SpringBean
    TransactionHistoryService service = Mock()

    @Unroll
    def "invalid #parameter value returns a consistent error before service invocation"() {
        when:
        def response = mockMvc.perform(
                get("/accounts/PLN-1/transactions").param(parameter, value))

        then:
        0 * service._
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.status').value(400))
                .andExpect(jsonPath('$.reason').value("Bad Request"))
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))
                .andExpect(jsonPath('$.message')
                        .value("Parameter '${parameter}' has an invalid value".toString()))

        where:
        parameter | value
        "page"    | "abc"
        "size"    | "abc"
        "page"    | "2147483648"
    }

    def "valid pagination reaches the service"() {
        when:
        def response = mockMvc.perform(
                get("/accounts/PLN-1/transactions")
                        .param("page", "1")
                        .param("size", "5"))

        then:
        1 * service.getTransactions(
                "PLN-1",
                { Pageable p -> p.pageNumber == 1 && p.pageSize == 5 },
                null, null, null, null, null) >> Page.empty()
        0 * service._
        response.andExpect(status().isOk())
                .andExpect(jsonPath('$.totalElements').value(0))
    }
}
```

`2147483648` jest liczbą zapisaną tekstowo, ale nie mieści się w zakresie
typu `int`. `0 * service._` potwierdza, że błędne żądanie nie dotarło do
serwisu. Test poprawnego żądania zabezpiecza prawidłową ścieżkę.

Test używa mocka serwisu i nie potrzebuje PostgreSQL. Podobnie jak w Labie
53, ogranicza kontekst do kontrolera i advice, bez ładowania konfiguracji JPA.

## 5. Uruchom testy

W PowerShell:

```powershell
.\gradlew.bat test --tests "com.delta.bank.api.controller.TransactionControllerConversionSpec" --tests "com.delta.bank.api.controller.TransactionControllerPaginationSpec"
```

Pierwsza klasa sprawdza konwersję i poprawną ścieżkę, druga — walidację
wartości, które zostały poprawnie przekonwertowane.

## Eksperymenty

1. Tymczasowo usuń nowy handler i porównaj odpowiedź dla `page=abc`.
   Przywróć go i sprawdź różnicę w polach JSON.
2. Wyślij `page=-1`: sprawdź, że zwracany jest ten sam kod
   `INVALID_REQUEST`, ale komunikat pochodzi z walidacji fabryki.
3. Dodaj do tabeli `size=2147483648`. Zwróć uwagę, że limit `100`
   z Laba 53 nie jest tu jeszcze sprawdzany — konwersja na `int` nie zachodzi.
4. Sprawdź `page=1&size=5` i zaobserwuj przekazany do serwisu `Pageable`.

**Poza zakresem:** `from`, `to` i kwoty są obecnie przyjmowane jako
`String` i parsowane w `TransactionHistoryService`. Ich błędy nie są
`MethodArgumentTypeMismatchException`; ten lab nie zmienia ich obsługi.
Parametry z `defaultValue` mogą też być inaczej traktowane przy pustej
wartości niż przy niepoprawnej liczbie — sprawdź to osobno.

## Pytania kontrolne

1. Dlaczego dla `page=abc` metoda kontrolera nie zostaje wywołana?
2. Czym różni się konwersja `page=abc` od walidacji `page=-1`?
3. Dlaczego `2147483648` nie jest poprawną wartością argumentu typu `int`?
4. Co sprawdza `0 * service._`, a czego nie sprawdza?
5. Dlaczego nie warto zwracać klientowi surowego komunikatu wyjątku Springa?
6. Dlaczego obsługa wyjątku w `@RestControllerAdvice` może wpłynąć również
   na inne kontrolery?

## Do zapamiętania

- Spring MVC konwertuje parametry przed wywołaniem metody kontrolera.
- Błąd konwersji i błąd walidacji wartości to dwa różne etapy.
- `@RestControllerAdvice` pozwala nadać takim błędom spójny kontrakt HTTP.
- Test MVC sprawdza zachowanie warstwy HTTP bez uruchamiania bazy danych.
