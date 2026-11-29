package com.delta.bank.api.controller

import com.delta.bank.application.service.TransactionHistoryService
import org.spockframework.spring.SpringBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.web.servlet.MockMvc
import spock.lang.Specification
import spock.lang.Unroll

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(controllers = TransactionController)
@ContextConfiguration(classes = [TransactionController, GlobalExceptionHandler])
class TransactionControllerConversionSpec extends Specification {

    @Autowired
    MockMvc mockMvc

    @SpringBean
    TransactionHistoryService service = Mock()

    @Unroll
    def "nieprawidłowa wartość parametru #parameter zwraca spójny błąd przed wywołaniem serwisu"() {
        when:
        def response = mockMvc.perform(
                get("/accounts/PLN-1/transactions")
                        .param(parameter, value))  // to poleci do kontrolera: TransactionController

        then:
        0 * service._
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.status').value(400))
                .andExpect(jsonPath('$.reason').value("Bad Request"))
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))
                .andExpect(jsonPath('$.message')
                        .value("Parameter '${parameter}' has an invalid value".toString()))

        where:
        parameter | value
        "page"    | "abc"
        "size"    | "abc"
        "page"    | "2147483648"
    }

    def "prawidłowa paginacja dociera do serwisu"() {
        when:
        def response = mockMvc.perform(
                get("/accounts/PLN-1/transactions")
                        .param("page", "1")
                        .param("size", "5"))

        then:
        // ten mock `service` sprawdza, czy serwis został wywołany z oczekiwanymi parametrami
        // symulacja wywołania serwisu z odpowiednimi parametrami paginacji
        // zwraca pustą stronę wyników, aby przetestować odpowiedź kontrolera
        // czyli, jeśli odpalamy taka metoda getTransactions("PLN-1", Pageable, null, null, null, null, null) to mock zwróci Page.empty()
        1 * service.getTransactions(
                "PLN-1",
                { Pageable p -> p.pageNumber == 1 && p.pageSize == 5 },
                null,
                null,
                null,
                null,
                null) >> Page.empty() // symulacja pustej strony wyników

        0 * service._ // żadnej innej interakcji z serwisem, co oznacza, że kontroler nie wywołał żadnych innych metod serwisu

        response.andExpect(status().isOk())
                .andExpect(jsonPath('$.totalElements').value(0))
    }
}