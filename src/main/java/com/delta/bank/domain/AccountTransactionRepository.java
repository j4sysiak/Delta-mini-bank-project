package com.delta.bank.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Repozytorium transakcji konta, oparte na Spring Data JPA.
 *
 * <p>Umożliwia:
 * <ul>
 *   <li>standardowe operacje CRUD z poziomu {@link JpaRepository},</li>
 *   <li>tworzenie elastycznych zapytań poprzez {@link JpaSpecificationExecutor},
 *       np. filtrowanie transakcji po typie, datach i kwotach.</li>
 * </ul>
 */
public interface AccountTransactionRepository
        extends JpaRepository<AccountTransactionEntity, Long>,
                 JpaSpecificationExecutor<AccountTransactionEntity> {



    /*
    Tej metody (i innych tutaj podobnych) nie ma jej w kodzie źródłowym.
    To jest metoda w interfejsie Spring Data JPA w pliku `src/main/java/com/delta/bank/domain/AccountTransactionRepository.java`,
    a jej implementację Spring generuje automatycznie w czasie uruchamiania aplikacji.

    Spring odczytuje nazwę metody:
     - `findByAccountNumber` \- filtr po `accountNumber`
     - `OrderByCreatedAtDesc` \- sortowanie malejąco po `createdAt`
     - `Pageable` \- obsługa stronicowania

    W praktyce Spring tworzy proxy dla repozytorium i wykonuje zapytanie równoważne mniej więcej temu:

        ```sql
        select \*
        from account_transaction
        where account_number = ?
        order by created_at desc
        ```

    z dołożonym `limit` / `offset` wynikającym z `Pageable`.

    Czyli:
     - ciała metody nie ma w tym pliku
     - implementacja powstaje dynamicznie przez Spring Data JPA
    * */
    Page<AccountTransactionEntity> findByAccountNumberOrderByCreatedAtDesc(String accountNumber, Pageable pageable);

    Page<AccountTransactionEntity> findByAccountNumberAndCreatedAtBetweenOrderByCreatedAtDesc(
            String accountNumber,
            LocalDateTime from,
            LocalDateTime to,
            Pageable pageable
    );

    // jest używana do idempotencji. Co oznacza, że jeśli już wykonaliśmy przelew o danym transferRequestId, to nie powinniśmy go wykonać ponownie.
    Optional<AccountTransactionEntity> findFirstByTransferRequestIdAndAccountNumberAndType(
            String transferRequestId,
            String accountNumber,
            TransactionType type
    );


    List<AccountTransactionEntity>
    findByAccountNumberOrderByCreatedAtDescIdDesc(String accountNumber, Pageable pageable);


    @Query("""
       select tx
       from AccountTransactionEntity tx
       where tx.accountNumber = :accountNumber
         and (
              tx.createdAt < :cursorCreatedAt
              or (tx.createdAt = :cursorCreatedAt and tx.id < :cursorId)
         )
       order by tx.createdAt desc, tx.id desc
       """)
    List<AccountTransactionEntity> findAfterCursor(
            @Param("accountNumber") String accountNumber,
            @Param("cursorCreatedAt") LocalDateTime cursorCreatedAt,
            @Param("cursorId") Long cursorId,
            Pageable pageable);
}