# Lab 58 — Java 21: oddziel funkcje preview od kodu aplikacji

## Dlaczego ten temat?

W Twoim projekcie kompilacja oraz testy mają włączone `--enable-preview`.
Ostatnio dodałeś tę opcję również do `bootRun`, ponieważ aplikacja nie
startowała bez niej. Przyczyną było użycie eksperymentalnych w Javie 21
*String Templates* (`STR."..."`) w klasach aplikacji.

W tym labie zastąpisz `STR` zwykłym łączeniem tekstu **tylko w trzech
klasach aplikacji**. Zachowasz wcześniejsze ćwiczenia Java 21 preview
w katalogu `lab`, ale sprawdzisz, czy ścieżka startowa mini-banku działa
bez flagi preview.

Nie zmieniaj wersji Javy, zależności, migracji ani wcześniejszych labów.
To ćwiczenie nie usuwa funkcji preview z całego projektu.

## 1. Dwie osobne decyzje: kompilacja i uruchamianie

W `build.gradle`:

- `tasks.withType(JavaCompile)` włącza preview dla **kompilatora**;
- `tasks.withType(Test)` włącza preview dla JVM uruchamiającej **testy**;
- `tasks.named('bootRun')` włącza preview dla JVM **aplikacji**.

Java 21 zawiera funkcje stabilne i funkcje preview. Wersja `21` sama nie
włącza funkcji preview. Co więcej, skompilowana klasa korzystająca z preview
jest specjalnie oznaczona: JVM nie załaduje jej bez `--enable-preview`.

Ważne: samo użycie `--enable-preview` podczas kompilacji **nie oznacza
każdej klasy jako preview**. Oznaczone są klasy faktycznie korzystające
z funkcji preview. Dlatego zwykłe klasy aplikacji mogą być uruchomione
bez tej flagi, nawet jeśli inne klasy projektu nadal jej potrzebują.

## 2. Zastąp `STR` w obsłudze błędów

Otwórz:
`src\main\java\com\delta\bank\api\controller\GlobalExceptionHandler.java`

W `handleTypeMismatch(...)` zastąp:

```java
STR."Parameter '\{ex.getName()}' has an invalid value"
```

przez:

```java
"Parameter '" + ex.getName() + "' has an invalid value"
```

Zachowaj tekst komunikatu, kod błędu i status HTTP.

## 3. Zastąp `STR` w serwisach

W pliku:
`src\main\java\com\delta\bank\application\service\TransactionHistoryService.java`

W metodach `parseDateTime(...)` i `parseAmount(...)` użyj odpowiednio:

```java
"Parameter '" + parameterName + "' must be a valid ISO local date-time"
```

```java
"Parameter '" + parameterName + "' must be a valid decimal number"
```

Pozostaw `ex` jako przyczynę `IllegalArgumentException`. Nie zmieniaj
warunków ani walidacji.

W pliku:
`src\main\java\com\delta\bank\application\service\BankAccountService.java`

Zastąp trzy wystąpienia `STR` następującymi wyrażeniami:

```java
"Account already exists: " + number
```

```java
"Transfer to " + to.getNumber()
```

```java
"Transfer from " + from.getNumber()
```

Zachowaj miejsca użycia i wszystkie pozostałe argumenty. Szczególnie ważne:
opisy przelewów są zapisywane w historii, więc tekst nie powinien się zmienić.
Nie edytuj przykładów w `src\main\java\com\delta\bank\lab`.

## 4. Dodaj test oznaczenia skompilowanych klas

Utwórz:
`src\test\groovy\com\delta\bank\PreviewBoundarySpec.groovy`

```groovy
package com.delta.bank

import spock.lang.Specification
import spock.lang.Unroll

class PreviewBoundarySpec extends Specification {

    @Unroll
    def "application class #resource is not marked as preview"() {
        when:
        def stream = getClass().getResourceAsStream(resource)
        assert stream != null : "Class resource not found: ${resource}"

        def versions = stream.withCloseable {
            def input = new DataInputStream(it)
            assert input.readUnsignedShort() == 0xCAFE
            assert input.readUnsignedShort() == 0xBABE
            [minor: input.readUnsignedShort(), major: input.readUnsignedShort()]
        }

        then:
        versions.major == 65
        versions.minor == 0

        where:
        resource << [
                "/com/delta/bank/api/controller/GlobalExceptionHandler.class",
                "/com/delta/bank/application/service/TransactionHistoryService.class",
                "/com/delta/bank/application/service/BankAccountService.class"
        ]
    }
}
```

Test czyta nagłówek pliku `.class`: po sygnaturze `CAFEBABE` znajdują się
wersje `minor` i `major`. Dla zwykłej klasy Javy 21 oczekujemy `65.0`;
klasa Javy 21 korzystająca z preview ma `65.65535`.

Ten test działa nawet wtedy, gdy JVM testowa ma włączone preview. Sprawdza
konkretne trzy klasy, **nie dowodzi**, że cały projekt ani wszystkie możliwe
ścieżki aplikacji są wolne od preview.

## 5. Usuń flagę tylko z `bootRun` i uruchom testy

Usuń z `build.gradle` blok dodany wcześniej:

```groovy
tasks.named('bootRun') {
    jvmArgs '--enable-preview'
}
```

Pozostaw opcje preview kompilatora i testów: inne ćwiczenia w projekcie
nadal ich wymagają.

W PowerShell uruchom:

```powershell
.\gradlew.bat test --tests "com.delta.bank.PreviewBoundarySpec" --tests "com.delta.bank.api.controller.TransactionControllerConversionSpec" --tests "com.delta.bank.api.controller.TransactionHistoryFilterValidationSpec"
```

Test nagłówków sprawdza oznaczenia trzech klas; testy MVC sprawdzają
zachowanie obsługi błędów. Nie potrzebują PostgreSQL.

## 6. Sprawdź start aplikacji bez preview

Najpierw upewnij się, że masz dostępny PostgreSQL skonfigurowany w
`application.yml`. Nie usuwaj istniejących kontenerów ani wolumenów.
Wyłącz poprzedni proces aplikacji, jeśli nadal zajmuje port 8080.

W oknie PowerShell, w którym chcesz uruchomić aplikację, sprawdź:

```powershell
Get-ChildItem Env:JAVA_TOOL_OPTIONS, Env:JDK_JAVA_OPTIONS -ErrorAction SilentlyContinue
```

Jeśli któraś zmienna zawiera `--enable-preview`, usuń **tylko tę opcję**
na czas próby lub otwórz okno bez niej. Uwaga: zmienne te mogą zawierać
również inne, potrzebne ustawienia. Przykładowo, jeśli `JAVA_TOOL_OPTIONS`
zawiera wyłącznie `--enable-preview`, możesz usunąć ją w bieżącym oknie:

```powershell
Remove-Item Env:\JAVA_TOOL_OPTIONS
```

Teraz uruchom:

```powershell
.\gradlew.bat bootRun
```

Oczekiwany wynik: aplikacja startuje bez `UnsupportedClassVersionError`.
W drugim oknie sprawdź:

```powershell
curl.exe -i http://localhost:8080/actuator/health
curl.exe -i "http://localhost:8080/accounts/PLN-1/transactions?page=abc"
curl.exe -i "http://localhost:8080/accounts/PLN-1/transactions?from=bad-date"
```

Pierwsze żądanie powinno zwrócić HTTP 200, a kolejne dwa HTTP 400 z kodem
`INVALID_REQUEST` i odpowiednimi komunikatami z Labów 54–55.
Nie wysyłają one operacji zmieniających stan kont.

Uruchamianie aplikacji nadal wykonuje **oczekujące migracje Flyway** na
skonfigurowanej bazie. Sprawdź adres bazy przed startem; `bootRun` nie jest
testem odizolowanym od danych.

## 7. Sprawdź zachowanie banku

Przy uruchomionej **dedykowanej** bazie testowej uruchom:

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
.\gradlew.bat test --tests "com.delta.bank.TransactionHistoryBoundariesSpec" --tests "com.delta.bank.TransferHistoryIdempotencySpec" --tests "com.delta.bank.TransactionSummarySpec"
```

Te testy korzystają z `BaseIntegrationSpec` i czyszczą tabele w `delta_test`
na porcie `5433`. Nie kieruj ich na bazę zawierającą potrzebne dane ani nie
uruchamiaj ich równolegle z innymi testami korzystającymi z tej bazy.

## Eksperymenty

1. Przed zmianą porównaj nagłówek klasy `GlobalExceptionHandler` z wynikiem
   po ponownej kompilacji. W PowerShell możesz użyć:

   ```powershell
   javap -verbose build\classes\java\main\com\delta\bank\api\controller\GlobalExceptionHandler.class | Select-String "minor version|major version"
   ```

2. Sprawdź analogicznie klasę z katalogu `lab`, która nadal używa `STR`.
   Nie uruchamiaj jej bez preview, jeśli jest oznaczona jako preview.
3. Tymczasowo przywróć jedno `STR` w serwisie i uruchom
   `PreviewBoundarySpec`. Po eksperymencie przywróć zwykłą składnię.

Nie zakładaj, że sukces `bootRun` wystarczy dla każdego możliwego wdrożenia:
osobno trzeba sprawdzić używane ścieżki, konfigurację IDE i uruchamianie JAR.
Przykłady labowe nadal zawierają funkcje preview.

## Pytania kontrolne

1. Dlaczego Java 21 nie włącza automatycznie funkcji preview?
2. Czym różni się flaga dla kompilatora od flagi dla JVM aplikacji?
3. Dlaczego pozostawiamy preview w kompilacji i testach?
4. Co oznaczają wartości `65` i `65535` w nagłówku klasy?
5. Czy test trzech plików `.class` gwarantuje brak preview w całym projekcie?
6. Dlaczego trzeba zachować dokładną treść opisu przelewu?

## Do zapamiętania

- Preview jest powiązane z konkretną wersją Javy i wymaga świadomego włączenia.
- Konfiguracja kompilacji, testów i `bootRun` dotyczy różnych procesów.
- Ćwiczenia preview mogą pozostać w projekcie, nawet jeśli start aplikacji
  nie potrzebuje preview — o ile nie ładuje klas, które go wymagają.
- Test klasy i test uruchomienia sprawdzają różne aspekty tego problemu.
