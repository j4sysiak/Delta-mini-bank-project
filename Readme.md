# Delta Mini Bank

## Cel

Mini-bank na **Java 21**, **Spring Boot 3**, **PostgreSQL w Dockerze** i **Spock/Groovy**.

## Środowiska

### Produkcja

- Docker Compose: `docker-compose.yml`
- PostgreSQL: `localhost:5432`
- Baza: `delta`
- Użytkownik: `delta`
- Hasło: `delta`

### Testy

- Docker Compose: `docker-compose.test.yml`
- PostgreSQL: `localhost:5433`
- Baza: `delta_test`
- Użytkownik: `delta`
- Hasło: `delta`

## Pliki konfiguracyjne Spring

### `src/main/resources/application.yml`

```yaml
spring:
  application:
    name: delta-mini-bank

  datasource:
    url: jdbc:postgresql://localhost:5432/delta
    username: delta
    password: delta
    driver-class-name: org.postgresql.Driver

  jpa:
    hibernate:
      ddl-auto: validate
    open-in-view: false
    properties:
      hibernate:
        format_sql: true

  flyway:
    enabled: true

server:
  port: 8080

bank:
  transfer:
    max-amount: 5000.00
    default-currency: PLN
  cursor:
    signing-key: ${BANK_CURSOR_SIGNING_KEY:}
```

### `src/test/resources/application-test.yml`

```yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5433/delta_test
    username: delta
    password: delta
    driver-class-name: org.postgresql.Driver

  jpa:
    hibernate:
      ddl-auto: validate
    open-in-view: false

  flyway:
    enabled: true
```

## Gradle

### `build.gradle`

```groovy
plugins {
    id 'java'
    id 'groovy'
    id 'org.springframework.boot' version '3.4.5'
    id 'io.spring.dependency-management' version '1.1.7'
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation 'org.springframework.boot:spring-boot-starter-web'
    implementation 'org.springframework.boot:spring-boot-starter-data-jpa'
    implementation 'org.springframework.boot:spring-boot-starter-validation'
    implementation 'org.flywaydb:flyway-core'
    implementation 'org.flywaydb:flyway-database-postgresql'
    implementation 'org.postgresql:postgresql'

    implementation localGroovy()

    testImplementation 'org.springframework.boot:spring-boot-starter-test'
    testImplementation platform('org.spockframework:spock-bom:2.3-groovy-3.0')
    testImplementation 'org.spockframework:spock-core'
    testImplementation 'org.spockframework:spock-spring'
    testRuntimeOnly 'org.junit.platform:junit-platform-launcher'
}

tasks.named('test') {
    useJUnitPlatform()
}

tasks.withType(Test).configureEach {
    testLogging {
        events 'passed', 'failed', 'skipped'
    }
}
```

## Database migration

### `src/main/resources/db/migration/V1__init_accounts.sql`

```sql
create table bank_accounts (
    number varchar(64) primary key,
    owner varchar(128) not null,
    balance numeric(19,2) not null,
    currency varchar(3) not null
);
```

## Aplikacja

### `src/main/java/com/delta/bank/DeltaApplication.java`

```java
package com.delta.bank;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class DeltaApplication {
    public static void main(String[] args) {
        SpringApplication.run(DeltaApplication.class, args);
    }
}
```

## DBVisualizer

### Profile

| Nazwa | Cel | Host | Port | DB | User |
|---|---|---:|---:|---|---|
| `bank-prod` | produkcja | `localhost` | `5432` | `delta` | `delta` |
| `bank-test` | testy | `localhost` | `5433` | `delta_test` | `delta` |
| `bank-admin` | techniczne / awaryjne | `localhost` | `5432` | `delta` | `postgres` |

## Uruchamianie

### Produkcja (lokalnie, bez kontenera aplikacji)

W tej sekcji „produkcja” oznacza lokalne uruchomienie aplikacji z bazą
`delta` na porcie `5432`, a nie gotową konfigurację rzeczywistego
środowiska produkcyjnego.

#### Klucz kursora

Aplikacja wymaga niepustej zmiennej środowiskowej `BANK_CURSOR_SIGNING_KEY`.
Klucz ma być losowymi 32 bajtami zakodowanymi w Base64. Jeśli go nie
ustawisz, aplikacja zatrzyma się przy starcie z błędem walidacji
`bank.cursor.signingKey`.

#### Przygotowanie klucza skryptem PowerShell

Uruchom [`Initialize-CursorSigningKey.ps1`](Initialize-CursorSigningKey.ps1)
z katalogu projektu, w tym samym oknie PowerShell, z którego uruchomisz
aplikację lub kontener:

```powershell
.\Initialize-CursorSigningKey.ps1
```

Skrypt szuka klucza kolejno w bieżącym procesie, w zmiennych użytkownika
Windows i w zmiennych komputera. Sprawdza, czy znaleziony klucz jest poprawnym
Base64 i ma co najmniej 32 bajty po dekodowaniu. Jeśli klucz jest niepoprawny,
zgłasza błąd zamiast go zastępować. Nowy klucz generuje tylko wtedy, gdy
w żadnym z tych miejsc nie ma wartości.

Skrypt nie wyświetla sekretu ani nie zapisuje go na stałe. Nie uruchamiaj go
przez `powershell.exe -File`: klucz ustawiony w osobnym procesie nie będzie
dostępny w Twoim terminalu. Jeśli skrypt wygenerował nowy klucz i chcesz
używać go po zamknięciu okna, zapisz go zgodnie z instrukcją poniżej.

#### Ręczne generowanie i zapis klucza

Jeśli nie używasz skryptu i nie masz jeszcze własnego klucza, możesz
wygenerować go ręcznie w PowerShell:

```powershell
$bytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $rng.GetBytes($bytes)
} finally {
    $rng.Dispose()
}
$env:BANK_CURSOR_SIGNING_KEY = [Convert]::ToBase64String($bytes)
```

Wartość ustawiona przez `$env:` jest dostępna tylko w bieżącym oknie i dla
uruchomionych z niego procesów. Aby w lokalnym środowisku zachować ten sam
klucz dla kolejnych sesji PowerShell, możesz zapisać go w zmiennych użytkownika
Windows. Najpierw sprawdź, czy chcesz zachować właśnie klucz ustawiony
w bieżącym oknie; poniższe polecenie **zastąpi** ewentualny wcześniejszy
klucz użytkownika:

```powershell
if ([string]::IsNullOrWhiteSpace($env:BANK_CURSOR_SIGNING_KEY)) {
    throw "Najpierw ustaw BANK_CURSOR_SIGNING_KEY w bieżącym oknie."
}
[Environment]::SetEnvironmentVariable(
    "BANK_CURSOR_SIGNING_KEY", $env:BANK_CURSOR_SIGNING_KEY, "User")
```

W nowym oknie PowerShell możesz wczytać zapisany klucz bez jego wyświetlania:

```powershell
$env:BANK_CURSOR_SIGNING_KEY = [Environment]::GetEnvironmentVariable(
    "BANK_CURSOR_SIGNING_KEY", "User")
```

#### Co zostało skonfigurowane w tym lokalnym środowisku

1. Sprawdzono zakresy zmiennej `BANK_CURSOR_SIGNING_KEY` dla bieżącego procesu,
   użytkownika Windows i komputera. W żadnym z nich nie było wcześniej klucza.
2. Wygenerowano kryptograficznie losowe 32 bajty przy użyciu
   `RandomNumberGenerator`.
3. Zakodowano bajty w Base64 i zapisano jako zmienną użytkownika Windows
   `BANK_CURSOR_SIGNING_KEY`. Sama wartość klucza nie została wypisana ani
   dodana do repozytorium.
4. Sprawdzono, że zapisana wartość jest poprawnym Base64 i dekoduje się do
   dokładnie 32 bajtów. Wartość odczytano do procesu PowerShell jedynie na
   czas sprawdzenia; nowe procesy powinny pobrać ją z zakresu `User` poleceniem
   powyżej.

Ten zapis dotyczy tylko lokalnego konta Windows, na którym wykonano
konfigurację. Nie jest częścią repozytorium i nie przeniesie się na inne
konto ani komputer. Na innym środowisku skonfiguruj własny sekret; nie
kopiuj klucza testowego do produkcji.

To rozwiązanie do lokalnej nauki: zmienna użytkownika Windows nie jest
menedżerem sekretów. W rzeczywistym środowisku produkcyjnym skonfiguruj
bezpieczny magazyn sekretów lub mechanizm platformy wdrożeniowej, który
przekaże tę zmienną aplikacji przy starcie. Nie zapisuj klucza w repozytorium,
logach ani w tym README. Klucz testowy z profilu `test` nie nadaje się do
produkcji.

Nie generuj nowego klucza przy każdym starcie. Po wdrożeniu podpisywania
HMAC z Laba 65 zmiana klucza unieważni wcześniej wydane tokeny kursora;
wszystkie współpracujące instancje aplikacji muszą używać tego samego klucza.
Do czasu ukończenia punktu 2 tego laba tokeny nie są jeszcze podpisywane.

#### Uruchomienie aplikacji

1. Uruchom bazę:

```powershell
docker compose up -d
```

2. Uruchom `.\Initialize-CursorSigningKey.ps1`, a potem w tym samym oknie
   PowerShell uruchom aplikację:

```powershell
if ([string]::IsNullOrWhiteSpace($env:BANK_CURSOR_SIGNING_KEY)) {
    throw "Brak BANK_CURSOR_SIGNING_KEY. Ustaw klucz przed uruchomieniem."
}
.\gradlew.bat bootRun
```

Jeśli uruchamiasz aplikację z IntelliJ, skonfiguruj tę samą zmienną
środowiskową w konfiguracji uruchomienia albo uruchom IDE w środowisku,
które ją zawiera. Otwarte wcześniej IDE nie przejmuje zmian z osobnego
okna PowerShell.

### Produkcja (aplikacja w Dockerze, baza już działa w Dockerze)

Jeśli chcesz uruchomić samą aplikację w kontenerze, a bazę PostgreSQL zostawić jako istniejący serwis Docker:
Uwaga baza na dockerze musi być uruchomiona wcześniej, np. przez `docker compose up -d`.

Przed wykonaniem poniższych poleceń uruchom
`.\Initialize-CursorSigningKey.ps1` w tym samym oknie PowerShell.
Opcja `-e BANK_CURSOR_SIGNING_KEY`
przekazuje jego wartość do kontenera bez wpisywania jej do polecenia. Zmienne
kontenera mogą być widoczne osobom mającym dostęp do Dockera; w rzeczywistym
środowisku produkcyjnym użyj mechanizmu sekretów swojej platformy.

```powershell
if ([string]::IsNullOrWhiteSpace($env:BANK_CURSOR_SIGNING_KEY)) {
    throw "Brak BANK_CURSOR_SIGNING_KEY. Ustaw klucz przed uruchomieniem."
}
docker stop delta-app
.\gradlew.bat bootJar
docker build -t delta-app .
docker run --rm -d `
  --name delta-app `
  -p 8080:8080 `
  -e SPRING_DATASOURCE_URL=jdbc:postgresql://host.docker.internal:5432/delta `
  -e SPRING_DATASOURCE_USERNAME=delta `
  -e SPRING_DATASOURCE_PASSWORD=delta `
  -e BANK_CURSOR_SIGNING_KEY `
  delta-app
```

Sprawdzenie:

```powershell
curl.exe http://localhost:8080/health
curl.exe http://localhost:8080/ready
curl.exe http://localhost:8080/live
curl.exe http://localhost:8080/actuator/health
```

Oczekiwane odpowiedzi:

```json
{"status":"UP","service":"delta-mini-bank"}
{"status":"READY","service":"delta-mini-bank"}
{"status":"ALIVE","service":"delta-mini-bank"}
{"status":"UP"}
```

Swagger:

```powershell
curl.exe http://localhost:8080/v3/api-docs
curl.exe http://localhost:8080/swagger-ui/index.html
```

### Testy integracyjne

Testy z aktywnym profilem `test` korzystają z osobnego klucza w
`src\test\resources\application-test.yml` i nie wymagają ustawiania
produkcyjnego `BANK_CURSOR_SIGNING_KEY`.

1. Uruchom bazę testową:

```bash
docker compose -f docker-compose.test.yml up -d
```

2. Uruchom testy:

```bash
./gradlew test
```

### Zatrzymywanie instancji (produkcja i test)

Jeżeli Spring Boot nie startuje, a port 8080 jest zajęty, sprawdź, który proces go blokuje:

```powershell
netstat -ano | findstr :8080
```

Następnie zabij konkretny PID:

```powershell
taskkill /PID <PID> /F
```

Jeśli chcesz sprawdzić port testowy 5433:

```powershell
netstat -ano | findstr :5433
```

Zatrzymanie kontenera produkcyjnego bazy:

```powershell
docker compose down
```

Zatrzymanie kontenera testowego bazy:

```powershell
docker compose -f docker-compose.test.yml down
```

Zatrzymanie kontenera aplikacji:

```powershell
docker stop delta-app
```

Jeżeli potrzebujesz zatrzymać produkcyjną bazę PostgreSQL i przypadkowo w tle działa Spring Boot:

```powershell
netstat -ano | findstr :8080
netstat -ano | findstr :5432
docker compose down
```

### Zatrzymanie testowej bazy

```bash
docker compose -f docker-compose.test.yml down
```

### Czyszczenie baz i reset Flyway

Jeśli w bazie testowej lub produkcyjnej zostaną zapisane stare migracje i pojawi się błąd typu `FlywayValidateException`, wykonaj reset środowiska:

```bash
# produkcja
docker compose down -v

# testy
docker compose -f docker-compose.test.yml down -v
```

Jeśli testowa baza nadal ma stare dane po resecie, można ją odtworzyć od zera:

```bash
docker rm -f delta-postgres-test
docker compose -f docker-compose.test.yml up -d --force-recreate --remove-orphans
```

Jeżeli chcesz wyczyścić bazę ręcznie na poziomie PostgreSQL:

```bash
docker exec delta-postgres-test psql -U delta -d delta_test -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;"

Uwaga to wyczyści wszystkie dane w bazie produkcyjnej i zresetuje historię migracji Flyway.
docker exec delta-postgres psql -U delta -d delta -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;"
```

Uwaga: to usunie dane i zresetuje historię migracji Flyway.

### Idempotency transferów

Ważne:

Po takiej zmianie musisz odświeżyć bazę testową/produkcyjną, jeśli `V4` już było zastosowane:

```bash
docker compose -f docker-compose.test.yml down -v
docker compose -f docker-compose.test.yml up -d
./gradlew test
```

Jeśli produkcja też już dostała `V4`, to analogicznie:

```bash
docker compose down -v
docker compose up -d
```

Jeśli chcesz, mogę teraz pójść dalej i zrobić krok 10: audyt + timestamps albo outbox/eventy.

### Zatrzymanie produkcji

1. Zatrzymaj aplikację Spring Boot:

```bash
Ctrl+C
```

2. Zatrzymaj bazę produkcyjną:

```bash
docker compose down
```

## Debug checklist

### `JAVA_HOME invalid`

```powershell
$env:JAVA_HOME = "C:\devtools\jdk-21.0.12.1+1"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
java -version
```

Jeśli `JAVA_HOME` jest niepoprawne, Gradle i Spring Boot nie uruchomią się.

### `Port 8080 already in use`

```powershell
netstat -ano | findstr :8080
taskkill /PID <PID> /F
```

To oznacza, że inna aplikacja lub poprzednia instancja Spring Boot nadal działa.

### `FlywayValidateException`

Zwykle oznacza, że historia migracji w bazie jest zanieczyszczona lub checksum się nie zgadza.

```powershell
docker compose down -v
docker compose -f docker-compose.test.yml down -v
```

Jeśli nadal problem występuje, zresetuj schemat bazy:

```powershell
docker exec delta-postgres-test psql -U delta -d delta_test -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;"
docker exec delta-postgres psql -U delta -d delta -c "DROP SCHEMA public CASCADE; CREATE SCHEMA public;"
```

### `No such file or directory` przy Dockerze

To zwykle oznacza, że kontener nie zdążył się jeszcze uruchomić.

```powershell
docker compose up -d
Start-Sleep -Seconds 5
docker ps
```

LUB sprawdź, czy kontener istnieje:

```powershell
docker ps -a
```

## Swagger / OpenAPI

Projekt może wystawiać dokumentację API przez Swagger UI.

### Dodanie zależności

```groovy
implementation 'org.springdoc:springdoc-openapi-starter-webmvc-ui:2.8.5'
```

> Wersja `2.8.x` jest kompatybilna z Spring Boot 3.4.x i Spring 6.2.x.

### Adresy po uruchomieniu aplikacji

- Swagger UI: `http://localhost:8080/swagger-ui/index.html`
- OpenAPI JSON: `http://localhost:8080/v3/api-docs`

### Uwagi

- Swagger jest przydatny do lokalnego testowania i nauki REST API.
- Nie wystawiaj publicznie Swagger UI bez zabezpieczeń w środowisku produkcyjnym.
- Jeżeli pojawia się błąd typu `NoSuchMethodError` lub `ControllerAdviceBean`, najczęściej oznacza to niezgodność wersji Spring / springdoc.

## Uwagi o testach Spock + Spring

- Testy integracyjne na Spring Boot + Spock wymagają bazowej klasy, np. `BaseIntegrationSpec`.
- `BaseIntegrationSpec` ustawia kontekst Springa i dynamiczne właściwości bazy testowej.
- `BankAccountRepositorySpec` dziedziczy po tej klasie i korzysta z testowego Postgresa na `localhost:5433`.
- Testy domenowe nadal mogą zostać zwykłymi specyfikacjami Spock bez Springa.

## DBVisualizer

### Profile

| Nazwa | Cel | Host | Port | DB | User |
|---|---|---:|---:|---|---|
| `bank-prod` | produkcja | `localhost` | `5432` | `delta` | `delta` |
| `bank-test` | testy | `localhost` | `5433` | `delta_test` | `delta` |
| `bank-admin` | techniczne / awaryjne | `localhost` | `5432` | `delta` | `postgres` |

## Java

- Wymagana: **Java 21**
- Zalecane `JAVA_HOME`: `C:\devtools\jdk-21.0.12.1+1`
