package com.delta.bank

import com.delta.bank.application.service.TransactionHistoryService
import com.delta.bank.domain.TransactionType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import spock.lang.Unroll

import java.sql.Timestamp
import java.time.LocalDateTime

class TransactionHistoryBoundariesSpec extends BaseIntegrationSpec {

    private static final String ACCOUNT = "PLN-5601"
    private static final String OTHER = "PLN-5602"
    private static final String LOWER_DATE = "2025-01-01T10:00:00"
    private static final String UPPER_DATE = "2025-01-01T12:00:00"

    @Autowired
    TransactionHistoryService historyService

    def setup() {
        insertTransaction(ACCOUNT, "DEPOSIT", "49.99", "before",
                "2025-01-01T09:59:59")
        insertTransaction(ACCOUNT, "DEPOSIT", "50.00", "lower",
                LOWER_DATE)
        insertTransaction(ACCOUNT, "DEPOSIT", "100.00", "middle",
                "2025-01-01T11:00:00")
        insertTransaction(ACCOUNT, "DEPOSIT", "150.00", "upper",
                UPPER_DATE)
        insertTransaction(ACCOUNT, "DEPOSIT", "150.01", "after",
                "2025-01-01T12:00:01")
        insertTransaction(ACCOUNT, "WITHDRAW", "100.00", "withdrawal",
                "2025-01-01T11:00:00")
        insertTransaction(OTHER, "DEPOSIT", "100.00", "other-account",
                "2025-01-01T11:00:00")
    }

    private void insertTransaction(String account, String type, String amount,
                                   String description, String date) {
        def timestamp = Timestamp.valueOf(LocalDateTime.parse(date))
        jdbcTemplate.update(
                """insert into bank_transactions
                   (account_number, type, amount, currency, description,
                    status, created_at, updated_at)
                   values (?, ?, ?, ?, ?, ?, ?, ?)""",
                account, type, new BigDecimal(amount), "PLN", description,
                "POSTED", timestamp, timestamp)
    }

    @Unroll
    def "zakres dat od=#from do=#to obejmuje dokładnie oczekiwane rekordy"() {
        when:
        def result = historyService.getTransactions(
                ACCOUNT, PageRequest.of(0, 20), TransactionType.DEPOSIT,
                from, to, null, null)

        then:
        result.totalElements == expected.size()
        result.content*.description.toSet() == expected.toSet()

        where:
        from       | to         | expected
        LOWER_DATE | null       | ["lower", "middle", "upper", "after"]
        null       | UPPER_DATE | ["before", "lower", "middle", "upper"]
        LOWER_DATE | UPPER_DATE | ["lower", "middle", "upper"]
        LOWER_DATE | LOWER_DATE | ["lower"]
    }

    @Unroll
    def "zakres kwot min=#min max=#max obejmuje dokładnie oczekiwane rekordy"() {
        when:
        def result = historyService.getTransactions(
                ACCOUNT, PageRequest.of(0, 20), TransactionType.DEPOSIT,
                null, null, min, max)

        then:
        result.totalElements == expected.size()
        result.content*.description.toSet() == expected.toSet()

        where:
        min     | max      | expected
        "50.00" | null     | ["lower", "middle", "upper", "after"]
        null    | "150.00" | ["before", "lower", "middle", "upper"]
        "50.00" | "150.00" | ["lower", "middle", "upper"]
        "50.00" | "50.00"  | ["lower"]
    }

    def "połączone filtry używają AND i nigdy nie obejmują innego konta"() {
        when:
        def result = historyService.getTransactions(
                ACCOUNT, PageRequest.of(0, 20), TransactionType.DEPOSIT,
                LOWER_DATE, UPPER_DATE, "50.00", "150.00")

        then:
        result.totalElements == 3
        result.content *.description.toSet() == ["lower", "middle", "upper"].toSet()
        // sprawdza, czy każdy zwrócony rekord należy do konta ACCOUNT.
        //  - every zwraca true, jeśli warunek jest spełniony dla wszystkich elementów.
        //  - it oznacza pojedynczy rekord z result.content.
        //  - it.accountNumber odczytuje numer konta

        /*
Pomyśl o tym jak o sprawdzeniu każdego elementu z listy result.content po kolei, i tak:
 - it oznacza jeden aktualnie sprawdzany rekord.
 - it.accountNumber == ACCOUNT sprawdza, czy numer konta tego rekordu to "PLN-5601".
 - every zwraca true tylko wtedy, gdy wszystkie rekordy przejdą to sprawdzenie.
        Czyli ten wiersz znaczy: „Czy każdy zwrócony rekord należy do konta PLN-5601?” */
        result.content .every { it.accountNumber == ACCOUNT }

        // „Czy każdy zwrócony rekord jest typu DEPOSIT?” */
        result.content .every { it.type == TransactionType.DEPOSIT }
    }

    def "paginacja raportuje całkowitą liczbę przefiltrowanych wierszy i nie ma duplikatów między stronami"() {
        given:
        // tworzy sortowanie wyników
        def sort = Sort.by(Sort.Direction.ASC, "createdAt", "id")

        when:
        def first = historyService.getTransactions(
                ACCOUNT,
                PageRequest.of(0, 2, sort),
                null,
                LOWER_DATE,
                UPPER_DATE,
                null,
                null)

        def second = historyService.getTransactions(
                ACCOUNT,
                PageRequest.of(1, 2, sort),
                null,
                LOWER_DATE,
                UPPER_DATE,
                null,
                null)

        then:
        first.totalElements == 4
        second.totalElements == 4
        first.totalPages == 2

        // Ta linia sprawdza, że pierwsza strona paginacji ma dokładnie 2 rekordy:
        first.content.size() == 2

        // Ta linia sprawdza, że druga strona paginacji ma dokładnie 2 rekordy:
        second.content.size() == 2

        // Ta linia sprawdza, że po połączeniu opisów z obu stron paginacji otrzymujemy dokładnie zestaw
        // ["lower", "middle", "withdrawal", "upper"]:
        (first.content *.description + second.content *.description).toSet() ==
                ["lower", "middle", "withdrawal", "upper"].toSet()

        (first.content*.id + second.content*.id).toSet().size() == 4
    }
}