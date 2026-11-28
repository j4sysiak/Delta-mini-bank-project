# Lab 52 — Spring Data JPA: dynamiczne filtry przez `Specification`

## Dlaczego ten temat?

`TransactionHistoryService.getTransactions(...)` ma obecnie kilka gałęzi
`if` dla kombinacji typu, dat i kwot. W repozytorium odpowiadają im
długie metody wyprowadzane z nazw. Przy kolejnych filtrach liczba
kombinacji szybko rośnie.

W tym labie zastąpisz tę logikę dynamicznym zapytaniem przez Spring Data
JPA `Specification`. Zachowasz endpoint i sygnaturę serwisu, ale filtry
będą dokładane niezależnie. Przy okazji poprawisz obsługę pojedynczych
granic: samego `from`, `to`, `minAmount` lub `maxAmount`.

Projekt pozostaje na Java 21, Spring Boot 3.4.5, Groovy dostarczanym
przez `localGroovy()` i Spock 2.3 dla Groovy 3.0. Nie zmieniaj wersji
Gradle ani zależności.

## 1. Dodaj klasę specyfikacji

Utwórz plik:
`src\main\java\com\delta\bank\domain\AccountTransactionSpecifications.java`

Zaimplementuj metodę:

```java
public static Specification<AccountTransactionEntity> forHistory(
        String accountNumber,
        TransactionType type,
        LocalDateTime from,
        LocalDateTime to,
        BigDecimal minAmount,
        BigDecimal maxAmount)
```

Zasady budowania specyfikacji:

1. Zawsze filtruj po `accountNumber`.
2. Jeśli `type != null`, dodaj równość `type = :type`.
3. Jeśli `from != null`, dodaj warunek `createdAt >= from`.
4. Jeśli `to != null`, dodaj warunek `createdAt <= to`.
5. Jeśli `minAmount != null`, dodaj warunek `amount >= minAmount`.
6. Jeśli `maxAmount != null`, dodaj warunek `amount <= maxAmount`.

Przykładowy szkielet:

```java
package com.delta.bank.domain;

import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public final class AccountTransactionSpecifications {

    private AccountTransactionSpecifications() {}

    public static Specification<AccountTransactionEntity> forHistory(
            String accountNumber,
            TransactionType type,
            LocalDateTime from,
            LocalDateTime to,
            BigDecimal minAmount,
            BigDecimal maxAmount) {

        Specification<AccountTransactionEntity> specification =
                (root, query, criteriaBuilder) ->
                        criteriaBuilder.equal(root.get("accountNumber"), accountNumber);

        // Dokładaj kolejne warunki przez specification = specification.and(...).
        // Dla LocalDateTime i BigDecimal użyj typowanych ścieżek:
        // root.<LocalDateTime>get("createdAt")
        // root.<BigDecimal>get("amount")

        return specification;
    }
}
```

Warunek zakresu dat i kwoty jest **włącznie** z dolną i górną granicą.
Nie używaj jednego `between`, bo każda granica ma być opcjonalna
i może działać samodzielnie.

## 2. Końcowa wersja `AccountTransactionRepository`

W pliku:
`src\main\java\com\delta\bank\domain\AccountTransactionRepository.java`
dodaj obsługę `Specification`. Po refaktoryzacji klasa powinna wyglądać
tak:

```java
package com.delta.bank.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.time.LocalDateTime;
import java.util.Optional;

public interface AccountTransactionRepository
        extends JpaRepository<AccountTransactionEntity, Long>,
                JpaSpecificationExecutor<AccountTransactionEntity> {

    Page<AccountTransactionEntity> findByAccountNumberOrderByCreatedAtDesc(
            String accountNumber,
            Pageable pageable);

    Page<AccountTransactionEntity> findByAccountNumberAndCreatedAtBetweenOrderByCreatedAtDesc(
            String accountNumber,
            LocalDateTime from,
            LocalDateTime to,
            Pageable pageable);

    Optional<AccountTransactionEntity> findFirstByTransferRequestIdAndAccountNumberAndType(
            String transferRequestId,
            String accountNumber,
            TransactionType type);
}
```

`findByAccountNumberOrderByCreatedAtDesc(...)` i
`findByAccountNumberAndCreatedAtBetweenOrderByCreatedAtDesc(...)`
pozostają potrzebne, bo obecna metoda `getSummary(...)` nadal ich używa.
Metoda `findFirstByTransferRequestIdAndAccountNumberAndType(...)`
jest używana do idempotencji.

Usuń metody filtrowania historii po typie, dacie i kwocie, które zostały
zastąpione `findAll(specification, pageable)`. Przed usunięciem sprawdź
wyszukiwaniem w projekcie, że nie mają innych wywołań.

## 3. Końcowa wersja `TransactionHistoryService.getTransactions(...)`

Dodaj import:

```java
import com.delta.bank.domain.AccountTransactionSpecifications;
```

Zastąp dotychczasową metodę `getTransactions(...)` tą implementacją.
Pozostaw pozostałą część klasy, w tym `getSummary(...)`, bez zmian:

```java
public Page<AccountTransactionEntity> getTransactions(String accountNumber,
                                                      Pageable pageable,
                                                      TransactionType type,
                                                      String from,
                                                      String to,
                                                      String minAmount,
                                                      String maxAmount) {
    LocalDateTime fromDate = from == null ? null : LocalDateTime.parse(from);
    LocalDateTime toDate = to == null ? null : LocalDateTime.parse(to);
    BigDecimal min = minAmount == null ? null : new BigDecimal(minAmount);
    BigDecimal max = maxAmount == null ? null : new BigDecimal(maxAmount);

    if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
        throw new IllegalArgumentException("'from' must not be after 'to'");
    }

    if (min != null && max != null && min.compareTo(max) > 0) {
        throw new IllegalArgumentException(
                "'minAmount' must not be greater than 'maxAmount'");
    }

    var specification = AccountTransactionSpecifications.forHistory(
            accountNumber, type, fromDate, toDate, min, max);

    return repository.findAll(specification, pageable);
}
```

`from` i `to` oraz `minAmount` i `maxAmount` mogą występować
niezależnie. Walidacja odwróconych zakresów ma zastosowanie, gdy podane
są obie granice. Nie zamieniaj błędnych dat ani kwot na `null` — wyjątek
parsowania powinien pozostać widoczny.

`getSummary(...)` w aktualnym kodzie nie korzysta z nowej specyfikacji.
Dlatego repozytorium zachowuje dwie metody wyszukiwania po koncie
i dacie. Obsługę niezależnej granicy dat w podsumowaniu można rozważyć
osobno; ten lab jej nie zmienia.

## 4. Test integracyjny z PostgreSQL

Utwórz:
`src\test\groovy\com\delta\bank\TransactionHistorySpecificationsSpec.groovy`

```groovy
package com.delta.bank

import com.delta.bank.application.service.BankAccountService
import com.delta.bank.application.service.TransactionHistoryService
import com.delta.bank.domain.TransactionType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort

class TransactionHistorySpecificationsSpec extends BaseIntegrationSpec {

    @Autowired
    BankAccountService accountService

    @Autowired
    TransactionHistoryService historyService

    private static final String ACCOUNT = "PLN-5201"
    private static final String FROM = "2000-01-01T00:00:00"
    private static final String TO = "2999-12-31T23:59:59"

    def "combines type date and inclusive amount filters"() {
        given:
        accountService.openAccount(ACCOUNT, "Alice", new BigDecimal("1000.00"), "PLN")
        accountService.deposit("spec-5201-a", ACCOUNT, new BigDecimal("50.00"))
        accountService.deposit("spec-5201-b", ACCOUNT, new BigDecimal("150.00"))
        accountService.withdraw("spec-5201-c", ACCOUNT, new BigDecimal("25.00"))

        when:
        def result = historyService.getTransactions(
                ACCOUNT,
                PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt")),
                TransactionType.DEPOSIT,
                FROM,
                TO,
                "50.00",
                "150.00")

        then:
        result.totalElements == 2
        result.content*.amount.collect { it.stripTrailingZeros().toPlainString() }.toSet() ==
                ["50", "150"].toSet()
        result.content.every { it.type == TransactionType.DEPOSIT }
    }

    def "supports a single lower amount bound"() {
        given:
        accountService.openAccount(ACCOUNT, "Alice", new BigDecimal("1000.00"), "PLN")
        accountService.deposit("spec-5202-a", ACCOUNT, new BigDecimal("50.00"))
        accountService.deposit("spec-5202-b", ACCOUNT, new BigDecimal("150.00"))

        when:
        def result = historyService.getTransactions(
                ACCOUNT,
                PageRequest.of(0, 20),
                null,
                null,
                null,
                "100.00",
                null)

        then:
        result.totalElements == 2
        result.content.every { it.amount.compareTo(new BigDecimal("100.00")) >= 0 }
    }

    def "rejects a reversed amount range"() {
        when:
        historyService.getTransactions(
                ACCOUNT,
                PageRequest.of(0, 20),
                null,
                null,
                null,
                "200.00",
                "100.00")

        then:
        thrown(IllegalArgumentException)
    }
}
```

Testy używają `BaseIntegrationSpec`, więc potrzebują PostgreSQL
testowego. Nie dodawaj `@Transactional`: baza jest czyszczona przez klasę
bazową przed każdym testem.

W pierwszym teście `openAccount` zapisuje początkowy wpis DEPOSIT
`1000.00`, ale filtr kwoty wyklucza go. W wynikach zostają dwa depozyty
w granicach oraz nie ma wypłaty, bo filtrujemy po typie.

## 5. Sprawdź endpoint i stare zachowanie

Istniejące `TransactionHistoryPaginationSpec` sprawdza filtr typu,
zakresu dat i zakresu kwot osobno. Po zmianie uruchom tę specyfikację
oraz `TransactionSummarySpec`, aby upewnić się, że nie zmieniłeś
podsumowania ani paginacji.

## Uruchomienie

Uruchom Docker Desktop i testową bazę:

```powershell
docker compose -f docker-compose.test.yml up -d --wait postgres-test
```

Następnie uruchom testy (PowerShell):

```powershell
.\gradlew.bat test --tests "com.delta.bank.TransactionHistorySpecificationsSpec" --tests "com.delta.bank.TransactionHistoryPaginationSpec" --tests "com.delta.bank.TransactionSummarySpec"
```

W Git Bash użyj `./gradlew` zamiast `.\gradlew.bat`.

**Uwaga:** testy bazujące na `BaseIntegrationSpec` wykonują `TRUNCATE`
na bazie `delta_test` na porcie `5433`. Nie kieruj ich na inną bazę
i nie uruchamiaj równolegle specyfikacji, które czyszczą tę samą bazę.

## Eksperymenty

1. Dodaj test dla samego górnego limitu `maxAmount`, bez `minAmount`.
2. Dodaj test dla `from` bez `to` i `to` bez `from`.
3. Dodaj test dla daty i kwoty dokładnie na granicy — potwierdź, że
   `>=` i `<=` obejmują wartości graniczne.
4. Dodaj sortowanie po `createdAt` i `id`, aby wynik był stabilny także
   wtedy, gdy wiele rekordów ma ten sam czas utworzenia. Sprawdź, czy
   endpoint pozwala klientowi wybrać bezpieczne pola sortowania.
5. Porównaj liczbę metod repozytorium przed i po refaktoryzacji.
   Które zapytania nadal warto zostawić jako metody nazwane?

## Jak o tym opowiedzieć

`Specification` reprezentuje predykat Criteria API, który można składać
przez `and` i `or`. Jest użyteczna, gdy wiele filtrów jest opcjonalnych
i ich kombinacje nie powinny wymagać osobnej metody repozytorium.

Zaletą jest kompozycja warunków i mniejsza liczba kombinacji metod.
Kosztem jest bardziej pośredni kod Criteria API oraz nazwy pól jako
łańcuchy tekstowe, które refaktoryzacja może przeoczyć. Dla kilku
stałych zapytań czytelna metoda repozytorium może być prostsza.

## Pytania kontrolne

1. Dlaczego `>= from` i `<= to` można składać niezależnie, a `between`
   nie wystarcza dla pojedynczej granicy?
2. Co dodaje `JpaSpecificationExecutor`?
3. Jak przekazać `Pageable`, nie tracąc paginacji ani sortowania?
4. Dlaczego walidujemy `min <= max` przed wywołaniem repozytorium?
5. Kiedy nazwana metoda Spring Data jest czytelniejsza od `Specification`?

## Do zapamiętania

- Opcjonalne filtry można składać niezależnie w jedną specyfikację.
- Przedziały kwot i czasu wymagają jawnej decyzji o włączności granic.
- `Pageable` przekazuj do `findAll(specification, pageable)`.
- Testuj kombinacje filtrów na prawdziwym PostgreSQL, nie tylko składanie obiektów Criteria.
