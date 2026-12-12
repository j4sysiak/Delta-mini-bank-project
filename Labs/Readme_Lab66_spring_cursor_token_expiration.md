# Lab 66 — Wygasanie podpisanych kursorów: `Duration`, `Instant` i `Clock`

W Labie 65 podpis HMAC pozwolił wykryć zmianę tokenu. Poprawnie podpisany
token nie miał jednak terminu ważności. Teraz dodasz limit czasu (TTL):
domyślnie **15 minut od wystawienia tokenu**. Wykorzystasz `Clock` z Laba 7,
żeby w Spocku sprawdzić granicę wygaśnięcia bez czekania.

Nie zmieniaj kontrolera, serwisu, DTO ani bazy danych. Klient nadal przesyła
`nextCursor` z poprzedniej odpowiedzi jako parametr `cursor`.

## 1. Dodaj konfigurację czasu życia

W `src\main\java\com\delta\bank\config\CursorTokenProperties.java` dodaj pole
`ttl` typu `java.time.Duration`, getter i setter. W `application.yml` w
istniejącej sekcji `bank.cursor`, obok `signing-key`, dodaj `ttl: 15m`.
Nie modyfikuj konfiguracji klucza. Profil `test` odziedziczy TTL z głównego
pliku, o ile nie ustawisz tam innej wartości.

W konstruktorze `TransactionCursorCodec` odrzuć `null`, `Duration.ZERO` oraz
ujemny TTL (`isNegative()`). Zgłoś `IllegalArgumentException` z czytelnym
komunikatem, np. `Cursor TTL must be positive`. Zapisz sprawdzony TTL w polu
`final`. Błędne ustawienie ma zatrzymać start aplikacji, a nie być
interpretowane jako „token nie wygasa”.

## 2. Wstrzyknij zegar

W pakiecie `com.delta.bank.config` dodaj klasę `CursorTimeConfiguration`
z `@Configuration` i metodą `@Bean Clock cursorClock()`, która zwraca
`Clock.systemUTC()`. Dodaj `Clock clock` jako drugi argument konstruktora
`TransactionCursorCodec` i zapisz go w polu `final`.

W `TransactionCursorCodecSpec.groovy` dostosuj helper `codecWithKey(...)`:
ustaw na tworzonym `CursorTokenProperties` również TTL i przekaż do
konstruktora `Clock.fixed(...)`. Możesz dodać argumenty `Clock` i `Duration`
z wartościami domyślnymi dla dotychczasowych przypadków. Testy, które już
używają mocka kodeka, nie potrzebują zegara.

## 3. Dodaj datę wygaśnięcia do podpisanego payloadu

W `TransactionCursorCodec.java` zmień **wewnętrzny** format payloadu:

```text
v2|createdAt|id|expiresAt
```

`createdAt` i `id` nadal wskazują pozycję transakcji w historii.
`expiresAt` jest osobnym `Instant` w formacie ISO-8601, np.
`2026-01-01T12:15:00Z`. Data transakcji nie ma wpływu na ważność tokenu.

1. W `encode` oblicz `expiresAt = clock.instant().plus(ttl)` i dopisz go do
   payloadu **przed** zakodowaniem i podpisaniem. Zostaw dotychczasowy
   format zewnętrzny: `base64url(payload).base64url(podpis)`.
2. W `decode` pozostaw kolejność z Laba 65: najpierw sprawdź HMAC, dopiero
   potem parsuj pola. W `parsePayload` wymagaj wersji `v2` i dokładnie
   czterech pól. Zachowaj walidację daty transakcji i dodatniego ID.
3. Odczytaj czwarte pole przez `Instant.parse(...)`. Jeżeli jest
   nieprawidłowe albo `!clock.instant().isBefore(expiresAt)`, użyj
   istniejącego `invalidToken()`. Jeżeli `parsePayload` korzysta z pola
   `clock`, usuń z tej metody `static`. `TransactionCursor` nadal zawiera
   tylko datę i ID transakcji.

Token jest ważny, gdy `teraz < expiresAt`; wygasa **dokładnie** w chwili
`expiresAt`. Po wdrożeniu stare tokeny `v1` są odrzucane, bo nie mają daty
wygaśnięcia. Klient wraca wtedy do pierwszej strony, wysyłając żądanie bez
`cursor`. Zmiana TTL wpływa na nowo wystawiane tokeny, nie zmienia daty
zapisanej w już wydanym tokenie `v2`.

## 4. Sprawdź granicę w Spocku

W `TransactionCursorCodecSpec.groovy` wystaw **jeden token** o `12:00:00Z`
przy TTL `15m`. Do odczytu twórz kodeki z tym samym kluczem, ale zegarami
`Clock.fixed(instant, ZoneOffset.UTC)` ustawionymi na różne chwile:

| Zegar przy odczycie | Oczekiwany wynik |
|---|---|
| `2026-01-01T12:14:59.999Z` | Ten sam `TransactionCursor` |
| `2026-01-01T12:15:00Z` | `IllegalArgumentException` |
| `2026-01-01T12:15:00.001Z` | `IllegalArgumentException` |

Wygeneruj token w `given:`, nie od nowa przy odczycie. Dla czytelności
możesz mieć osobny test sukcesu i tabelę `where:` dla dwóch przypadków
wygaśnięcia. Nie używaj `Thread.sleep(...)`.

Zaktualizuj stałą `PAYLOAD` i pozostałe ręczne payloady do `v2`, tam gdzie
test nie dotyczy wersji. W teście niepoprawnego ID lub daty transakcji
pozostaw prawidłowe, przyszłe `expiresAt`, żeby token był odrzucony z
właściwego powodu. Użyj istniejącego `signPayload(...)`, by dodać osobne
przypadki dla niepoprawnej daty wygaśnięcia i poprawnie podpisanego `v1`.
Zachowaj też testy zmian payloadu i podpisu oraz dodaj przypadki
`null`, zerowego i ujemnego TTL dla konstruktora.

## 5. Sprawdź kontrakt HTTP

W `TransactionHistoryCursorSpec.groovy` dodaj test wygasłego tokenu. Użyj
konfiguracji `CursorTokenProperties` i zegara `Clock` wstrzykniętych przez
Springa. Utwórz na potrzeby testu osobny kodek z tymi samymi właściwościami,
ale z `Clock.offset(clock, properties.getTtl().plusSeconds(1).negated())`.
Taki kodek wystawi token, którego termin ważności już minął według zegara
aplikacji. Nie używaj tego przesuniętego zegara do weryfikacji.

Wyślij token jako `cursor` przez `mockMvc.perform(...)`, nie przez
`fetchPage(...)` (ten helper oczekuje HTTP 200). Sprawdź HTTP 400 oraz
`errorCode == "INVALID_REQUEST"`. Zachowaj test, który przechodzi przez
wszystkie strony ze świeżymi tokenami.

Uruchom testy jednostkowe bez bazy:

```powershell
.\gradlew.bat test --tests "com.delta.bank.TransactionCursorCodecSpec"
```

Do testów integracyjnych uruchom dedykowany PostgreSQL na porcie `5433`.
Jeżeli istniejący kontener `delta-postgres-test` jest zatrzymany, użyj
`docker start delta-postgres-test` i poczekaj na status `healthy`.
Jeśli kontenera nie ma, użyj Compose:

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
```

Gdy baza testowa jest gotowa:

```powershell
.\gradlew.bat test --tests "com.delta.bank.TransactionHistoryCursorSpec" --tests "com.delta.bank.TransactionOpenApiSpec"
```

## Pytania kontrolne

1. Dlaczego data transakcji nie może być podstawą do liczenia TTL?
2. Dlaczego `expiresAt` musi być częścią podpisanego payloadu?
3. Co powinien zrobić klient, jeśli token wygaśnie w połowie przeglądania historii?
