package com.delta.bank

import com.delta.bank.application.service.TransactionHistoryService
import com.delta.bank.domain.AccountTransactionRepository
import com.delta.bank.domain.TransactionSummaryRepository
import com.delta.bank.domain.TransactionSummaryTotals
import com.delta.bank.api.dto.TransactionCursorCodec
import spock.lang.Specification

class TransactionSummaryOverflowSpec extends Specification {

    def "podsumowanie jawnie zgłasza błąd, gdy liczba transakcji (2147483648L) przekracza zakres typu int"() {
        given:
        def historyRepository = Mock(AccountTransactionRepository)
        def summaryRepository = Mock(TransactionSummaryRepository)
        def service = new TransactionHistoryService(
                historyRepository, summaryRepository, Mock(TransactionCursorCodec))

        when:
        service.getSummary("PLN-1", null, null)

        then:
        // Sprawdza, że metoda summarize na mocku summaryRepository została wywołana dokładnie raz z określonymi argumentami.
        // to my tutaj decydujemy co ma zwrócić metoda summarize, aby zasymulować sytuację, w której liczba transakcji przekracza zakres typu int.
        1 * summaryRepository.summarize("PLN-1", null, null) >>
                new TransactionSummaryTotals(
                        2147483648L, BigDecimal.ZERO, BigDecimal.ZERO)
        0 * historyRepository._ // Sprawdza, że nie wywołano żadnej innej metody na mocku historyRepository.
                                // bo podsumowanie powinno zgłosić błąd zanim spróbuje pobrać transakcje z repozytorium.
                                // a zgłasza błąd, bo liczba transakcji (2147483648L) przekracza zakres typu int.
        thrown(ArithmeticException)
    }
}