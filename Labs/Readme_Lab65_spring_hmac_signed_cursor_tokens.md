# Lab 65 — Podpisywanie tokenów kursora przez HMAC-SHA-256

## Cel

W Labie 64 zastąpiłeś parę parametrów kursora jednym tokenem Base64 URL-safe.
Base64 koduje dane, ale nie wykrywa ich modyfikacji. W tym labie dodasz do
tokenu podpis HMAC-SHA-256, który pozwoli serwerowi odrzucić zmieniony token.

Kontrakt endpointu pozostaje bez zmian:

```text
GET /accounts/{number}/transactions/cursor?size=20&cursor=<token>
```

Wewnętrzny format tokenu zmieni się na:

```text
base64url(payload).base64url(signature)
```

Podpis obejmuje zakodowany payload. Klient przekazuje token bez zmian i nie
musi znać jego wewnętrznego formatu.

**Ważne:** HMAC zapewnia integralność i autentyczność tokenu, ale nie
poufność — payload nadal można odkodować. Podpisany kursor nie jest
uwierzytelnieniem użytkownika ani uprawnieniem do odczytu konta. Autoryzację
konta nadal należy sprawdzać niezależnie.

**Wymagania:** ukończone Laby 64 i 50. Nie dodawaj zewnętrznych zależności.

## 1. Dodaj typowaną konfigurację sekretu

Utwórz klasę:

```text
src\main\java\com\delta\bank\config\CursorTokenProperties.java
```

Użyj wzorca z `BankTransferProperties`:

- `@ConfigurationProperties(prefix = "bank.cursor")`,
- `@Validated`,
- pole `signingKey` typu `String`,
- `@NotBlank`,
- getter i setter.

Zarejestruj tę klasę w `DeltaApplication` obok `BankTransferProperties`.
Nie usuwaj istniejącej konfiguracji.

W `src\main\resources\application.yml` dodaj:

```yaml
bank:
  cursor:
    signing-key: ${BANK_CURSOR_SIGNING_KEY}
```

Nie dodawaj klucza produkcyjnego do repozytorium i nie ustawiaj przykładowego
sekretu jako domyślnej wartości. Aplikacja ma wymagać klucza z konfiguracji
środowiska.

W `src\test\resources\application-test.yml` dodaj klucz przeznaczony
wyłącznie do testów:

```yaml
bank:
  cursor:
    signing-key: MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=
```

To Base64 reprezentujące 32 bajty testowych danych. Nie używaj tego klucza
poza testami.

W środowisku lokalnym wygeneruj własny, losowy klucz o długości 32 bajtów.
W PowerShell możesz ustawić go dla bieżącego procesu tak:

```powershell
$bytes = [System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32)
$env:BANK_CURSOR_SIGNING_KEY = [Convert]::ToBase64String($bytes)
```

Zmienna będzie dostępna dla aplikacji uruchomionej z tego samego okna
PowerShell. Wygeneruj klucz ponownie po otwarciu nowego okna.

## 2. Zmień `TransactionCursorCodec`

Plik:

```text
src\main\java\com\delta\bank\api\dto\TransactionCursorCodec.java
```

Wstrzyknij `CursorTokenProperties` do kodeka przez konstruktor. Przy
tworzeniu kodeka:

1. Zdekoduj `signingKey` standardowym `Base64.getDecoder()`.
2. Odrzuć klucz, który nie jest poprawnym Base64 albo dekoduje się do mniej
   niż 32 bajtów.
3. Zachowaj zdekodowane bajty w polu kodeka; nie konwertuj klucza na `String`
   ani nie zapisuj go w logach.

Do obliczania podpisu użyj standardowych klas Javy:

- `javax.crypto.Mac`,
- `javax.crypto.spec.SecretKeySpec`,
- algorytmu `HmacSHA256`,
- `java.security.MessageDigest`.

W `encode`:

1. Utwórz payload tak jak w Labie 64, np.
   `v1|2025-01-01T12:00:00|42`.
2. Zakoduj payload przez `Base64.getUrlEncoder().withoutPadding()`.
3. Oblicz HMAC-SHA-256 z zakodowanego payloadu w kodowaniu ASCII.
4. Zakoduj bajty podpisu URL-safe Base64 bez paddingu.
5. Zwróć `zakodowanyPayload + "." + zakodowanyPodpis`.

W `decode`:

1. Wymagaj dokładnie dwóch części rozdzielonych kropką.
2. Zdekoduj payload i podpis; niepoprawne kodowanie odrzuć jako
   `IllegalArgumentException`.
3. Oblicz oczekiwany podpis z zakodowanej części payloadu.
4. Porównaj oczekiwany i otrzymany podpis przez
   `MessageDigest.isEqual(expected, actual)`. Nie porównuj podpisów operatorem
   `==`.
5. Przy niezgodnym podpisie rzuć `IllegalArgumentException`.
6. **Dopiero po poprawnym sprawdzeniu podpisu** sparsuj payload tak jak
   w Labie 64: sprawdź wersję, datę i dodatnie `id`.

`Mac` nie jest bezpieczny do współdzielenia między równoległymi wywołaniami.
Twórz i inicjalizuj osobną instancję `Mac` dla każdego obliczenia podpisu.
Jeśli `HmacSHA256` nie jest dostępny lub nie da się zainicjalizować klucza,
zgłoś jawny wyjątek z przyczyną — nie zwracaj pustego podpisu.

Wiadomość błędu nie powinna ujawniać, czy to payload, czy podpis był
niepoprawny. Wystarczy ogólny komunikat o nieprawidłowym tokenie. Nie loguj
tokenu ani klucza.

## 3. Zaktualizuj testy kodeka

Zaktualizuj `TransactionCursorCodecSpec`. Kodek wymaga teraz konfiguracji,
więc utwórz w teście `CursorTokenProperties`, ustaw testowy klucz przez setter
i przekaż obiekt do konstruktora kodeka. Użyj tego samego testowego klucza
co w `application-test.yml`.

Zachowaj dotychczasowe testy poprawnego round-trip i błędnego payloadu.
Dodaj testy sprawdzające:

1. Poprawny token zawiera dokładnie jedną kropkę.
2. Zmiana jednego znaku w części payloadu powoduje
   `IllegalArgumentException`.
3. Zmiana jednego znaku w części podpisu powoduje
   `IllegalArgumentException`.
4. Token podpisany innym kluczem zostaje odrzucony.
5. Brak separatora, dodatkowy separator i niepoprawne Base64 są odrzucane.
6. Klucz niepoprawny jako Base64 oraz klucz krótszy niż 32 bajty są odrzucane
   przy tworzeniu kodeka.

Do testu zmodyfikowanego tokenu najpierw wygeneruj poprawny token, podziel go
na payload i podpis, zmień pojedynczy znak jednej części i złóż token ponownie.
Nie oczekuj konkretnego podpisu — zależy od klucza i payloadu.

Po zmianie konstruktora kodeka zaktualizuj również bezpośrednie miejsca,
które go tworzą, np. test integracyjny paginacji i testy tworzące
`TransactionHistoryService`. Testy korzystające z kontekstu Spring powinny
otrzymywać konfigurację testową z aktywnego profilu `test`.

## 4. Zachowaj zachowanie endpointu

Nie zmieniaj `TransactionController`, `TransactionHistoryService` ani
kontraktu `TransactionCursorPageResponse` poza wstrzyknięciem nowej
konfiguracji do kodeka i aktualizacją konstruktora. Prawidłowy token nadal
powinien pobierać następną stronę, a nieprawidłowy token powinien zostać
zamieniony przez `GlobalExceptionHandler` na HTTP 400 z
`errorCode == "INVALID_REQUEST"`.

Kursor nie jest powiązany z numerem konta. Serwis nadal musi filtrować
transakcje po numerze konta podanym w ścieżce. Posiadanie poprawnego podpisu
nie może dawać dostępu do innego konta.

## 5. Uruchom testy

Testy integracyjne korzystają z dedykowanej bazy `delta_test` na porcie
`5433` i czyszczą jej tabele. Uruchom je sekwencyjnie; nie kieruj ich do bazy
deweloperskiej.

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionCursorCodecSpec" --tests "com.delta.bank.TransactionHistoryCursorSpec" --tests "com.delta.bank.TransactionOpenApiSpec"
```

Testy uruchamiane z profilem `test` powinny użyć klucza z
`application-test.yml`. Do lokalnego uruchomienia aplikacji użyj własnego
`BANK_CURSOR_SIGNING_KEY`, wygenerowanego w punkcie 1.

## Pytania kontrolne

1. Dlaczego HMAC wykrywa modyfikację tokenu, a samo Base64 tego nie robi?
2. Dlaczego podpis należy sprawdzić przed parsowaniem payloadu?
3. Dlaczego do porównania podpisów używamy `MessageDigest.isEqual`?
4. Czy HMAC szyfruje payload? Co nadal można odczytać z tokenu?
5. Co się stanie z tokenami klientów, jeśli klucz podpisujący zostanie
   zmieniony?
6. Dlaczego poprawny podpis nie zastępuje autoryzacji dostępu do konta?

## Do zapamiętania

- HMAC-SHA-256 zapewnia integralność i autentyczność danych względem posiadacza
  sekretu, ale nie zapewnia poufności.
- Sekret musi pochodzić z konfiguracji środowiska, a nie z kodu źródłowego.
- Podpis weryfikuj przed zaufaniem danym payloadu.
- Nie używaj poprawnego tokenu jako dowodu uprawnień użytkownika.
- Zmiana klucza unieważnia tokeny podpisane poprzednim kluczem.
