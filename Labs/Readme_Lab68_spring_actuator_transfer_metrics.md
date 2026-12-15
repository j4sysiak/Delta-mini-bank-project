# Lab 68 — Metryki przelewów: Micrometer, Spring Boot Actuator i Spock

## Cel

W tym labie przechodzisz do **obserwowalności aplikacji**. Dodasz licznik,
który rozróżnia wykonane przelewy od ponowień rozpoznanych jako duplikaty.
Obie sytuacje już zwracają HTTP 200, więc sam status HTTP nie wystarcza
do ich odróżnienia.

Projekt ma już `spring-boot-starter-actuator`. Nie dodawaj zależności.
Nie zmieniaj reguł przelewu, jego transakcji bazodanowej ani kontraktu HTTP.

## 1. Ustal, co liczysz

Użyj jednej nazwy metryki `bank.transfer.results` i tagu `outcome`.
Tag rozdziela licznik na dwie serie:

| Wynik `POST /accounts/transfer` | Wpływ na licznik |
| --- | --- |
| HTTP 200, `executed: true` | `outcome=executed` rośnie o 1 |
| HTTP 200, `executed: false` | `outcome=duplicate` rośnie o 1 |
| Żądanie odrzucone, np. HTTP 409 przy braku środków | Żadna seria nie rośnie |

Liczysz wyniki przygotowane przez kontroler, nie zaksięgowane operacje
ani odpowiedzi odebrane przez klienta. Metryka jest narzędziem monitoringu,
nie źródłem danych o saldach czy audytem finansowym.

Nie dodawaj tagów z numerem konta, `requestId` ani kwotą. Takie wartości
ujawniałyby dane lub tworzyły nową serię dla wielu żądań. `outcome` ma
tylko dwie możliwe wartości.

## 2. Zarejestruj liczniki w Springu

Utwórz `src\main\java\com\delta\bank\observability\TransferMetrics.java`.
Oznacz klasę jako `@Component` i wstrzyknij w konstruktorze
`io.micrometer.core.instrument.MeterRegistry`.

1. Zarejestruj w konstruktorze dwa obiekty `Counter` przez
   `registry.counter("bank.transfer.results", "outcome", "executed")`
   oraz analogiczne wywołanie dla `"duplicate"`. Zapisz je w dwóch
   polach `final`. Dzięki rejestracji przy starcie obie serie zaczynają
   od zera, nawet jeśli jeszcze nie było przelewu.
2. Dodaj metodę `void recordResult(boolean executed)`. Ma wybrać
   właściwy licznik i wywołać `increment()` dokładnie raz.

W `BankAccountController.java` dodaj `TransferMetrics` jako drugi argument
konstruktora i zapisz go w polu. W metodzie `transfer(...)` zachowaj
dotychczasowe wywołanie serwisu i zbuduj `TransactionResultResponse`
jak dotąd, ale przypisz odpowiedź do zmiennej lokalnej. Dopiero wtedy
wywołaj `transferMetrics.recordResult(executed)` i zwróć tę odpowiedź.
Jeśli `service.transfer(...)` albo późniejszy odczyt salda rzuci wyjątek,
licznik nie wzrośnie. Obsługę wyjątków zostaw bez zmian.

## 3. Sprawdź przyrosty w Spocku, bez bazy

Rozszerz istniejący test
`src\test\groovy\com\delta\bank\api\controller\BankAccountControllerWebSpec.groovy`.
Zostaw `@WebMvcTest` i `@SpringBean BankAccountService service = Mock()`.
Test ma używać prawdziwego `TransferMetrics`, a nie jego mocka.

1. Dodaj wewnętrzną statyczną klasę `MetricsTestConfiguration`
   z `@TestConfiguration` z pakietu `org.springframework.boot.test.context`.
   W niej zadeklaruj metodę `@Bean` zwracającą `new SimpleMeterRegistry()`
   (`io.micrometer.core.instrument.simple.SimpleMeterRegistry`).
2. Do istniejącego `@Import` dopisz `TransferMetrics` oraz
   `BankAccountControllerWebSpec.MetricsTestConfiguration`.
   Dodaj w specyfikacji pole `@Autowired MeterRegistry meterRegistry`.
3. Dodaj helper do odczytu licznika:

   ```groovy
   private double transferCount(String outcome) {
       meterRegistry.get("bank.transfer.results")
               .tag("outcome", outcome)
               .counter()
               .count()
   }
   ```

Dodaj test tabelaryczny w stylu `given / when / then / where`. Przed żądaniem
odczytaj obie serie. Wyślij poprawne żądanie przez `MockMvc`, na wzór
istniejącego testu przelewu z HTTP 409. Ustaw w `then:` wynik mocka
`service.transfer(...)` na `executed` z tabeli, a dla `service.find(...)`
zwróć konto źródłowe, żeby kontroler mógł odczytać saldo.
Sprawdź HTTP 200, `jsonPath('$.executed').value(executed)` i oba przyrosty:

| `executed` z mocka | Przyrost `executed` | Przyrost `duplicate` |
| --- | --- | --- |
| `true` | 1 | 0 |
| `false` | 0 | 1 |

W istniejącym teście HTTP 409 dodaj analogiczne porównanie przed i po:
obie serie muszą zostać bez zmian. Porównuj **przyrost**, a nie całkowitą
wartość licznika — Spring może współdzielić rejestr między testami.

```powershell
.\gradlew.bat test --tests "com.delta.bank.api.controller.BankAccountControllerWebSpec"
```

## 4. Zobacz obie serie w Actuatorze

`application.yml` udostępnia domyślnie `health,info`. Nie zmieniaj tej
listy na stałe. Do ręcznego ćwiczenia uruchom aplikację lokalnie, po
standardowym przygotowaniu środowiska deweloperskiego, z dodatkowymi
argumentami:

```powershell
.\gradlew.bat bootRun '--args=--server.address=127.0.0.1 --management.endpoints.web.exposure.include=health,info,metrics'
```

W drugim oknie PowerShell odczytaj obie serie (`COUNT` w `measurements`):

```powershell
Invoke-RestMethod 'http://127.0.0.1:8080/actuator/metrics/bank.transfer.results?tag=outcome:executed' |
    Select-Object -ExpandProperty measurements

Invoke-RestMethod 'http://127.0.0.1:8080/actuator/metrics/bank.transfer.results?tag=outcome:duplicate' |
    Select-Object -ExpandProperty measurements
```

### Test przez Swagger UI

Otwórz `http://127.0.0.1:8080/swagger-ui/index.html`. Jeśli nie masz
kont do ćwiczeń w lokalnej bazie, utwórz dwa konta przez `POST /accounts`.
Numery muszą być unikalne w tej bazie:

```json
{
  "number": "LAB68-A",
  "owner": "Lab 68",
  "balance": "100.00",
  "currency": "PLN"
}
```

```json
{
  "number": "LAB68-B",
  "owner": "Lab 68",
  "balance": "20.00",
  "currency": "PLN"
}
```

Następnie w `POST /accounts/transfer` wykonaj przelew między tymi kontami:

```json
{
  "requestId": "lab68-transfer-001",
  "fromAccount": "LAB68-A",
  "toAccount": "LAB68-B",
  "amount": "10.00"
}
```

Pierwsza odpowiedź powinna zawierać `executed: true`; seria
`outcome=executed` powinna wzrosnąć o 1. Wyślij dokładnie to samo żądanie
ponownie, zachowując ten sam `requestId`. Odpowiedź powinna zawierać
`executed: false`, a seria `outcome=duplicate` powinna wzrosnąć o 1.
Ponownie odczytaj wartości metryk poleceniami PowerShell powyżej.

Jeśli wybrane numery kont już istnieją, użyj innych, nieużywanych numerów.
Konta muszą mieć tę samą walutę, a konto źródłowe wystarczające saldo.
Bez filtra `tag` endpoint pokazuje zsumowany `COUNT` obu serii. Lokalny
rejestr przechowuje liczniki w pamięci, więc po restarcie aplikacji
zaczynają od zera.

## Pytania kontrolne

1. Dlaczego sam status HTTP 200 nie pozwala policzyć wykonanych przelewów?
2. Dlaczego w testach porównujesz przyrost, a nie bieżącą wartość licznika?
3. Co by się stało z liczbą serii, gdyby `requestId` był tagiem metryki?
