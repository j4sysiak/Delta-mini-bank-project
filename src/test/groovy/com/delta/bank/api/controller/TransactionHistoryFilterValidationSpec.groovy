package com.delta.bank.api.controller

import com.delta.bank.application.service.TransactionHistoryService
import com.delta.bank.domain.AccountTransactionRepository
import org.spockframework.spring.SpringBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.domain.Specification
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.web.servlet.MockMvc
import com.delta.bank.api.dto.TransactionCursorCodec
import spock.lang.Unroll

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

import com.delta.bank.domain.TransactionSummaryRepository
import com.delta.bank.domain.TransactionSummaryTotals
import java.time.LocalDateTime

@WebMvcTest(controllers = TransactionController)
@ContextConfiguration(classes = [
        TransactionController,
        GlobalExceptionHandler,
        TransactionHistoryService
])
class TransactionHistoryFilterValidationSpec extends spock.lang.Specification {

    @Autowired
    MockMvc mockMvc

    @SpringBean
    AccountTransactionRepository repository = Mock()

    @SpringBean
    TransactionSummaryRepository summaryRepository = Mock()

    /**
     * Udostępnia mock kodeka jako bean, który Spring może wstrzyknąć
     * przy uruchamianiu kontekstu {@code @WebMvcTest}.
     * Te testy sprawdzają walidację filtrów, a nie działanie kursora.
     */
    @SpringBean
    TransactionCursorCodec cursorCodec = Mock()

    @Unroll
    def "odrzuca nieprawidłowy parametr #parameter dla #endpoint przed odczytem z repozytorium"() {
        when:
        def response = mockMvc.perform(
                get("/accounts/PLN-1/${endpoint}").param(parameter, value))

        then:
        0 * repository._
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.status').value(400))
                .andExpect(jsonPath('$.reason').value("Bad Request"))
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))
                .andExpect(jsonPath('$.message').value(message))

        where:
        endpoint       | parameter   | value        | message
        "transactions" | "from"      | "bad-date"   | "Parameter 'from' must be a valid ISO local date-time"
        "transactions" | "to"        | "2025-02-30T10:00:00" | "Parameter 'to' must be a valid ISO local date-time"
        "transactions" | "minAmount" | "secret-123" | "Parameter 'minAmount' must be a valid decimal number"
        "transactions" | "maxAmount" | "1,50"       | "Parameter 'maxAmount' must be a valid decimal number"
        "summary"      | "from"      | "bad-date"   | "Parameter 'from' must be a valid ISO local date-time"
        "summary"      | "to"        | "bad-date"   | "Parameter 'to' must be a valid ISO local date-time"
    }

    @Unroll
    def "odrzuca odwrócony zakres dat dla #endpoint"() {
        when:
        def response = mockMvc.perform(
                get("/accounts/PLN-1/${endpoint}")
                        .param("from", "2025-02-01T00:00:00")
                        .param("to", "2025-01-01T00:00:00"))

        then:
        0 * summaryRepository._
        0 * repository._
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))
                .andExpect(jsonPath('$.message').value("'from' must not be after 'to'"))

        where:
        endpoint << ["transactions", "summary"]
    }

    def "odrzuca odwrócony zakres kwot"() {
        when:
        def response = mockMvc.perform(get("/accounts/PLN-1/transactions")
                .param("minAmount", "200")
                .param("maxAmount", "100"))

        then:
        0 * repository._
        0 * summaryRepository._
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))
                .andExpect(jsonPath('$.message')
                        .value("'minAmount' must not be greater than 'maxAmount'"))
    }

    def "równe granice dat i kwot trafiają do repozytorium"() {
        when:
        def response = mockMvc.perform(get("/accounts/PLN-1/transactions")
                .param("from", "2025-01-01T00:00:00")
                .param("to", "2025-01-01T00:00:00")
                .param("minAmount", "100.00")
                .param("maxAmount", "100.00"))

        then:
        1 * repository.findAll(_ as Specification, _ as Pageable) >> Page.empty()
        0 * repository._
        response.andExpect(status().isOk())
                .andExpect(jsonPath('$.totalElements').value(0))
    }

    def "summary nadal akceptuje pojedynczą dolną granicę daty"() {
        when:
        def response = mockMvc.perform(get("/accounts/PLN-1/summary") // leci do kontrolera TransactionController.getSummary(), który wywołuje metodę summaryRepository.summarize z null jako toDate
                .param("from", "2025-01-01T00:00:00"))  // to odpala metodę summaryRepository.summarize z null jako toDate

        then:
        1 * summaryRepository.summarize(
                "PLN-1", LocalDateTime.parse("2025-01-01T00:00:00"), null) >>
                new TransactionSummaryTotals(0L, BigDecimal.ZERO, BigDecimal.ZERO)
        0 * repository._  // Sprawdza, że nie wywołano żadnej metody na mocku repository, co oznacza, że kontroler nie próbował pobierać transakcji z repozytorium.
        0 * summaryRepository._  // Sprawdza, że nie wywołano żadnej innej metody na mocku summaryRepository, co oznacza, że kontroler nie próbował wykonywać innych operacji na repozytorium podsumowań.
        response.andExpect(status().isOk())
                .andExpect(jsonPath('$.transactionCount').value(0))
    }
}