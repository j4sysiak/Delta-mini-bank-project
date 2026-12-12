# Lab 67 — Rotacja klucza HMAC dla tokenów kursora

W Labie 66 dodałeś czas ważności kursora. Teraz nauczysz aplikację zmieniać
klucz podpisujący tak, aby klient mógł dokończyć paginację ze starym tokenem,
dopóki ten nie wygaśnie. Przy okazji przećwiczysz konfigurację Spring Boot,
składanie warunków w Javie i testy migracji w Spocku.

**Zasada:** nowe tokeny podpisujesz tylko kluczem aktywnym. Przy odczycie
akceptujesz podpis klucza aktywnego lub jednego opcjonalnego klucza
poprzedniego. Nadal sprawdzasz datę wygaśnięcia z Laba 66.

Nie zmieniaj endpointu, DTO, bazy ani formatu tokenu `v2`. Zachowaj istniejącą
zmienną `BANK_CURSOR_SIGNING_KEY` i skrypt uruchomieniowy.

## 1. Dodaj opcjonalny poprzedni klucz

W `src\main\java\com\delta\bank\config\CursorTokenProperties.java` dodaj
pole `previousSigningKey` typu `String`, getter i setter. Nie oznaczaj tego
pola jako wymagane. W `src\main\resources\application.yml` dopisz do
istniejącej sekcji `bank.cursor`, obok `signing-key` i `ttl`:

```yaml
    previous-signing-key: ${BANK_CURSOR_PREVIOUS_SIGNING_KEY:}
```

Brak wartości (`null` albo `""`) oznacza, że poprzedni klucz nie jest
skonfigurowany. Podany klucz musi być poprawnym Base64 i zawierać po
zdekodowaniu co najmniej 32 bajty, tak samo jak aktywny. Odrzuć również
wartość składającą się wyłącznie z białych znaków oraz poprzedni klucz,
który po zdekodowaniu jest identyczny z aktywnym. Błędna konfiguracja ma
zatrzymać start aplikacji. Nie wypisuj kluczy w logach ani wyjątkach.

## 2. Zmień `TransactionCursorCodec`

1. Zastąp pole `signingKey` dwoma polami `final` typu `SecretKeySpec`:
   `activeSigningKey` i `previousSigningKey`. Wydziel z konstruktora wspólną
   metodę odczytu i walidacji klucza. Użyj jej także dla poprzedniego
   klucza, jeśli został podany. Porównuj zdekodowane bajty, nie tekst Base64.
2. Zmień `sign(...)` tak, żeby przyjmowała także wybrany `SecretKeySpec`.
   Zachowaj osobną instancję `Mac` dla każdego wywołania.
3. W `encode` zawsze używaj `activeSigningKey`. W `decode` najpierw sprawdź
   podpis z aktywnym kluczem przez `MessageDigest.isEqual(...)`. Jeśli się
   nie zgadza i masz poprzedni klucz, sprawdź podpis także z nim.
4. Jeśli żaden klucz nie pasuje, rzuć istniejący `invalidToken()`. Jeśli
   któryś pasuje, wywołaj `parsePayload(...)` dokładnie raz. Nie zmieniaj
   jego walidacji: token podpisany poprzednim kluczem nadal wygasa.

Klient wciąż otrzymuje `base64url(payload).base64url(podpis)` i przekazuje
go jako `cursor`. Podpisy odrzucone przez oba klucze nadal dają HTTP 400
z `INVALID_REQUEST`.

## 3. Odtwórz zmianę klucza w Spocku

W `src\test\groovy\com\delta\bank\TransactionCursorCodecSpec.groovy`
rozszerz helper tworzący kodek o opcjonalny poprzedni klucz. Zachowaj
dotychczasowe wywołania helpera. Użyj dwóch różnych kluczy testowych A i B
oraz `Clock.fixed(...)` z Laba 66. Nie konfiguruj tych kluczy w środowisku.

| Konfiguracja czytającego kodeka | Token | Oczekiwany wynik |
| --- | --- | --- |
| Aktywny B, poprzedni A | Świeży token wystawiony wcześniej z A | Zwraca ten sam kursor |
| Tylko aktywny B | Świeży token wystawiony po zmianie | Zwraca ten sam kursor |
| Tylko aktywny A | Ten sam świeży token wystawiony po zmianie | Odrzuca token |
| Tylko aktywny B | Wcześniejszy token wystawiony z A | Odrzuca token |
| Aktywny B, poprzedni A | Token z A odczytany dokładnie przy `expiresAt` | Odrzuca token |

Token „wystawiony po zmianie” wygeneruj kodekiem z aktywnym B i poprzednim
A. Sprawdzenie go dwoma kodekami, z samym B i z samym A, potwierdza, że
poprzedni klucz służy tylko do weryfikacji. W ostatnim przypadku nie wystawiaj
nowego tokenu po zmianie zegara — przesuń wyłącznie zegar kodeka odczytującego.

Dodaj też testy konstruktora dla poprzedniego klucza, który nie jest
poprawnym Base64, ma 31 bajtów lub powiela aktywny klucz. Brak poprzedniego
klucza ma nadal działać jak w Labie 66.

## 4. Uruchom testy

Test kodeka nie potrzebuje bazy:

```powershell
.\gradlew.bat test --tests "com.delta.bank.TransactionCursorCodecSpec"
```

Następnie uruchom testy endpointu z testową bazą `delta_test` na porcie
`5433`. Jeśli `delta-postgres-test` jest zatrzymany, użyj
`docker start delta-postgres-test` i poczekaj na `healthy`.

```powershell
.\gradlew.bat test --tests "com.delta.bank.TransactionHistoryCursorSpec" --tests "com.delta.bank.TransactionOpenApiSpec"
```

## 5. Opisz rotację własnymi słowami

W tym ćwiczeniu symulujesz **jedną instancję** aplikacji. Przy planowej
rotacji najpierw przenosisz A do konfiguracji klucza poprzedniego, ustawiasz
B jako aktywny i uruchamiasz aplikację z tym zestawem. A usuwasz dopiero, gdy
upłynie maksymalny TTL tokenów wystawionych z A, liczony od chwili, gdy
aplikacja przestała nim podpisywać. W tym czasie nie rozpoczynaj kolejnej
rotacji — masz miejsce tylko na jeden poprzedni klucz.

Jeśli klucz A wyciekł, nie zachowuj go dla zgodności: usuń go od razu,
nawet jeśli część klientów musi zacząć od pierwszej strony. Przy wielu
instancjach prosta wymiana konfiguracji po jednej instancji nie wystarcza
do bezprzerwowej rotacji: stara instancja nie zna B i może odrzucić świeży
token podpisany przez nową.
