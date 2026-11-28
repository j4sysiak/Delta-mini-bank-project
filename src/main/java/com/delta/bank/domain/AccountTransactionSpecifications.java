package com.delta.bank.domain;

import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/*
Zasady budowania specyfikacji:

Zawsze filtruj po accountNumber.
Jeśli type != null, dodaj równość type = :type.
Jeśli from != null, dodaj warunek createdAt >= from.
Jeśli to != null, dodaj warunek createdAt <= to.
Jeśli minAmount != null, dodaj warunek amount >= minAmount.
Jeśli maxAmount != null, dodaj warunek amount <= maxAmount.


To jest **instrukcja**, jak zbudować filtr JPA dla historii transakcji.

- `accountNumber` zawsze musi pasować.
- Pozostałe parametry dodają filtr tylko wtedy, gdy nie są `null`.
- Warunki łączone są przez **AND**:
  - typ transakcji
  - zakres dat
  - zakres kwoty
* */

/** * Klasa narzędziowa budująca warunki filtrowania historii transakcji.
 * * <p>Metoda {@link #forHistory(String, TransactionType, LocalDateTime, LocalDateTime, BigDecimal, BigDecimal)} tworzy obiekt JPA
 * * {@link Specification},   zawsze ogranicza wynik do podanego numeru konta.
 * * Każdy opcjonalny parametr z wartością inną niż {@code null} dodaje kolejny * warunek filtrowania.</p>
 * * * <p>Łączenie warunków odbywa się za pomocą {@code AND}, dlatego transakcja musi
 * * jednocześnie spełniać wszystkie podane kryteria.
 * * Klasa nie tworzy obiektów ani nie wykonuje zapytań — tylko opisuje warunki dla repozytorium JPA.</p>
 * */
public final class AccountTransactionSpecifications {

    private AccountTransactionSpecifications() {}

    public static Specification<AccountTransactionEntity> forHistory(
            String accountNumber,
            TransactionType type,
            LocalDateTime from,
            LocalDateTime to,
            BigDecimal minAmount,
            BigDecimal maxAmount) {

        // zawsze ogranicza wynik do podanego numeru konta
        Specification<AccountTransactionEntity> specification =
                (root, query, criteriaBuilder) ->
                        criteriaBuilder.equal(root.get("accountNumber"), accountNumber);

        // Dokładaj kolejne warunki przez specification = specification.and(...).

        // Warunek zakresu dat i kwoty jest włącznie z dolną i górną granicą.
        // Nie używaj jednego between, bo każda granica ma być opcjonalna i może działać samodzielnie.
        // Dla LocalDateTime i BigDecimal użyj typowanych ścieżek:
        // root.<LocalDateTime>get("createdAt")
        // root.<BigDecimal>get("amount")

        return specification;
    }
}