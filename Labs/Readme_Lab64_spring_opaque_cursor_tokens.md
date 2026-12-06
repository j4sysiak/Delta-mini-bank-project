# Lab 64 — Opaque cursor tokeny dla paginacji

## Cel

W Labie 62 klient pobiera następną stronę, przekazując dwa osobne parametry:
`cursorCreatedAt` i `cursorId`. W odpowiedzi `nextCursor` zawiera te same
dwa pola. To działa, ale klient musi znać szczegóły wewnętrznego kursora.

W tym labie zastąpisz je pojedynczym tokenem:

```text
GET /accounts/PLN-6201/transactions/cursor?size=2&cursor=eyJ...
```

Odpowiedź nadal zawiera `hasNext` i `nextCursor`, ale `nextCursor` będzie
pojedynczym tekstem, a nie obiektem z polami `createdAt` i `id`.

Przećwiczysz kodowanie Base64 URL-safe w Javie, walidację danych wejściowych,
oddzielenie formatu kursora od logiki paginacji i testowanie kontraktu API.

**Wymagania:** ukończone Laby 62 i 63. Nie dodawaj zewnętrznych zależności.
Nie zmieniaj kolejności wyników, zakresu `size` ani zapytań do bazy.

## 1. Ustal nowy kontrakt

Zachowaj endpoint:

```text
GET /accounts/{number}/transactions/cursor
```

Zmień parametry żądania:

| Parametr | Znaczenie |
|---|---|
| `size` | Opcjonalny rozmiar strony, domyślnie `20`, zakres `1..100` |
| `cursor` | Opcjonalny token z `nextCursor` poprzedniej odpowiedzi |

Pierwsze żądanie nie zawiera `cursor`. Kolejne żądania przekazują go bez
modyfikacji. Gdy `hasNext` jest `false`, `nextCursor` nadal ma wartość `null`.

Przykładowa odpowiedź:

```json
{
  "content": [],
  "hasNext": true,
  "nextCursor": "djF8MjAyNS0wMS0wMVQxMjowMDowMHw0Mg"
}
```

Nie oczekuj konkretnej wartości tokenu w testach integracyjnych — zależy ona
od daty i identyfikatora ostatniego elementu strony.

## 2. Dodaj kodek kursora

Utwórz klasę `TransactionCursorCodec` w pakiecie:

```text
src\main\java\com\delta\bank\api\dto
```

Kodek powinien udostępniać dwie operacje:

```java
String encode(TransactionCursor cursor)
TransactionCursor decode(String token)
```

Zaimplementuj prosty, wersjonowalny format payloadu:

```text
v1|createdAt|id
```

Przykładowy payload przed zakodowaniem:

```text
v1|2025-01-01T12:00:00|42
```

Do kodowania użyj standardowych klas Javy:

- `Base64.getUrlEncoder().withoutPadding()`,
- `Base64.getUrlDecoder()`,
- `StandardCharsets.UTF_8`.

Po zdekodowaniu sprawdź, czy payload ma dokładnie trzy części, wersja to
`v1`, data jest poprawnym `LocalDateTime`, a `id` jest dodatnią liczbą
całkowitą. Niepoprawny token, data lub identyfikator powinny zakończyć się
`IllegalArgumentException` z czytelnym komunikatem. Jeśli parsowanie daty
lub liczby rzuca wyjątek, opakuj go w `IllegalArgumentException`, zachowując
przyczynę.

Nie używaj domyślnego kodowania znaków systemu. Kodek ma działać tak samo na
każdym systemie operacyjnym.

> Base64 URL-safe to kodowanie, nie szyfrowanie ani podpis. Token można
> odkodować i zmienić. Nie umieszczaj w nim sekretów i nie traktuj go jako
> dowodu uprawnień do konta.

## 3. Dodaj testy kodeka

Utwórz test Spocka:

```text
src\test\groovy\com\delta\bank\TransactionCursorCodecSpec.groovy
```

Przetestuj co najmniej:

1. `encode` i `decode` round-trip: wynik dekodowania ma tę samą datę i `id`.
2. Token używa alfabetu URL-safe i nie kończy się znakiem `=`.
3. Odrzucenie niepoprawnego Base64.
4. Odrzucenie payloadu z brakującymi lub dodatkowymi częściami.
5. Odrzucenie nieznanej wersji.
6. Odrzucenie błędnej daty, nienumerycznego `id`, zera i ujemnego `id`.

W danych testowych użyj stałej daty, na przykład
`2025-01-01T12:00:00`, oraz dodatniego `id`.

## 4. Podłącz token do paginacji

Zmień `TransactionCursorPageResponse`, tak aby `nextCursor` miał typ
`String` zamiast `TransactionCursor`. Zaktualizuj opis `@Schema`, aby jasno
mówił, że pole jest nieprzezroczystym tokenem dla następnej strony i jest
`null`, gdy `hasNext` ma wartość `false`.

W `TransactionHistoryService`:

1. Wstrzyknij `TransactionCursorCodec`.
2. Zmień metodę `getTransactionsAfterCursor`, aby przyjmowała jeden opcjonalny
   `cursor` zamiast `cursorCreatedAt` i `cursorId`.
3. Jeśli token jest obecny, zdekoduj go do daty i identyfikatora. Jeśli go
   nie ma, pobierz pierwszą stronę tak jak dotychczas.
4. Zachowaj walidację `size` oraz pobieranie `size + 1` rekordów.
5. Gdy istnieje następna strona, zakoduj datę i `id` ostatniej zwracanej
   transakcji. Gdy `hasNext` jest `false`, zwróć `nextCursor = null`.

Nie twórz kursora na podstawie dodatkowego rekordu `size + 1` — kursor musi
wskazywać ostatnią transakcję zwróconą klientowi.

Zmień `TransactionController.getTransactionsAfterCursor`, aby przyjmował
query parameter `cursor` i przekazywał go do serwisu. Usuń z tej metody
parametry `cursorCreatedAt` oraz `cursorId`. Pozostałe endpointy pozostaw
bez zmian.

## 5. Zaktualizuj testy integracyjne i OpenAPI

W `TransactionHistoryCursorSpec` zmień kolejne żądania tak, aby przekazywały
wartość `nextCursor` jako pojedynczy parametr `cursor`.

Zachowaj dotychczasowe asercje sprawdzające:

- sortowanie malejąco po `createdAt`, a następnie `id`,
- brak pominiętych i zduplikowanych transakcji pomiędzy stronami,
- `nextCursor` obecny, gdy `hasNext` jest `true`,
- `nextCursor` równy `null`, gdy `hasNext` jest `false`,
- pustą stronę dla pustego konta,
- odrzucenie `size` poza zakresem.

Dodaj przypadki endpointu odrzucające niepoprawny token i token z nieobsługiwaną
wersją. Sprawdź status `400` i `errorCode == "INVALID_REQUEST"`.

Zaktualizuj `TransactionOpenApiSpec`:

- oczekiwane parametry endpointu to `number`, `size` i `cursor`,
- `cursor` jest opcjonalnym parametrem query typu string,
- usuń asercje dotyczące `cursorCreatedAt` i `cursorId`,
- sprawdź, że schemat `nextCursor` w `TransactionCursorPageResponse` jest
  typu string i opisuje token.

OpenAPI ma opisywać nowy kontrakt, ale testy kodeka i testy integracyjne nadal
muszą sprawdzać jego rzeczywiste zachowanie.

## 6. Uruchom testy

Testy integracyjne dziedziczą po `BaseIntegrationSpec` i czyszczą tabele
w dedykowanej bazie `delta_test`. Uruchom je sekwencyjnie; nie kieruj ich do
bazy deweloperskiej.

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionCursorCodecSpec" --tests "com.delta.bank.TransactionHistoryCursorSpec" --tests "com.delta.bank.TransactionOpenApiSpec"
```

## Pytania kontrolne

1. Dlaczego kodowanie URL-safe jest wygodne dla parametru query?
2. Dlaczego token musi być walidowany po dekodowaniu, mimo że powstał w naszej
   aplikacji?
3. Dlaczego Base64 nie zapewnia poufności ani integralności danych?
4. Dlaczego kursor wskazuje ostatni element zwrócony klientowi, a nie dodatkowy
   rekord pobrany do sprawdzenia `hasNext`?
5. Co należałoby zmienić w kodeku, aby dodać format `v2`, zachowując czytelny
   błąd dla nieobsługiwanej wersji?

## Do zapamiętania

- Token upraszcza kontrakt klienta, ale nie powinien ujawniać zależności API od
  wielu pól kursora.
- Dekodowanie danych z żądania nie zwalnia z walidacji.
- Base64 jest kodowaniem, a nie zabezpieczeniem.
- Testuj osobno kodek, zachowanie endpointu i dokument OpenAPI.
