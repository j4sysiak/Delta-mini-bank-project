package com.delta.bank

import com.delta.bank.application.service.BankAccountService
import com.delta.bank.application.service.TransactionHistoryService
import com.delta.bank.domain.TransactionType
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort

// Testy używają BaseIntegrationSpec, więc potrzebują PostgreSQL testowego.
// Nie dodawaj @Transactional: baza jest czyszczona przez klasę bazową przed każdym testem.

class TransactionHistorySpecificationsSpec extends BaseIntegrationSpec {

    @Autowired
    BankAccountService accountService

    @Autowired
    TransactionHistoryService historyService

    private static final String ACCOUNT = "PLN-5201"
    private static final String FROM = "2000-01-01T00:00:00"
    private static final String TO = "2999-12-31T23:59:59"

    // W pierwszym teście openAccount zapisuje początkowy wpis DEPOSIT 1000.00, ale filtr kwoty wyklucza go.
    // W wynikach zostają dwa depozyty w granicach oraz nie ma wypłaty, bo filtrujemy po typie.
    def "Definiuje test integracyjny - łączy filtry typu, daty i włącznie zakresu kwot"() {
        given:
        accountService.openAccount(ACCOUNT, "Alice", new BigDecimal("1000.00"), "PLN")
        accountService.deposit("spec-5201-a", ACCOUNT, new BigDecimal("50.00"))
        accountService.deposit("spec-5201-b", ACCOUNT, new BigDecimal("150.00"))
        accountService.withdraw("spec-5201-c", ACCOUNT, new BigDecimal("25.00"))

        when:
        // result powinien zawierać tylko dwa depozyty w granicach kwot, a nie zawierać wypłaty ani początkowego depozytu 1000.00.
        // to jest nasz elastyczny filtr, który może być użyty w różnych kombinacjach: typ, data, kwota.
        def result = historyService.getTransactions(
                ACCOUNT,
                PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt")),
                TransactionType.DEPOSIT,
                FROM,
                TO,
                "50.00",
                "150.00")

        then:
        result.totalElements == 2  // Wyniki zawierają tylko dwa depozyty w granicach kwot, a nie zawierają wypłaty ani początkowego depozytu 1000.00.

        // Ta linia zbiera kwoty transakcji z result.content i porównuje je z zestawem ["50", "150"].
        //*.amount pobiera pole amount z każdego elementu.
        //collect { ... } usuwa końcowe zera i zamienia kwoty na tekst.
        //toSet() usuwa duplikaty i pozwala porównać zestaw bez względu na kolejność.
        result.content *.amount.collect { it.stripTrailingZeros().toPlainString() }.toSet() ==
                ["50", "150"].toSet()
        result.content.every { it.type == TransactionType.DEPOSIT }
    }

    def "Definiuje test integracyjny - obsługuje pojedynczy dolny limit kwoty"() {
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
        // Ta linia sprawdza, że filtr od kwoty 100.00 zwrócił dwie transakcje: początkowy depozyt 1000.00 utworzony przez openAccount oraz depozyt 150.00.
        // Depozyt 50.00 jest poniżej limitu i nie trafia do wyników.
        // W tym teście nie ma filtra typu transakcji, więc początkowy depozyt też jest liczony.
        result.totalElements == 2
        result.content.every { it.amount.compareTo(new BigDecimal("100.00")) >= 0 }
    }

    def "Definiuje test integracyjny - odrzuca odwrócony zakres kwot"() {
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