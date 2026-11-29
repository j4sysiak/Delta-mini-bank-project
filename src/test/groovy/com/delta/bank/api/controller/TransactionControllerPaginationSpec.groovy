package com.delta.bank.api.controller

import com.delta.bank.application.service.TransactionHistoryService
import org.spockframework.spring.SpringBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.web.servlet.MockMvc
import spock.lang.Specification
import spock.lang.Unroll

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

// Ten test wycinka MVC potwierdza, że walidacja dzieje się przed wywołaniem serwisu i wyjątek jest mapowany na odpowiedź HTTP.
// Nie uruchamia JPA ani PostgreSQL.
// Jeżeli w Twojej wersji Gradle/Spock użycie @ContextConfiguration razem z @WebMvcTest powoduje problem z konfiguracją kontekstu,
// porównaj je z działającą specyfikacją MVC z Laba 47 — nie dodawaj DeltaApplication, bo włączyłoby konfigurację JPA do testu webowego.

@WebMvcTest(controllers = TransactionController)
@ContextConfiguration(classes = [TransactionController, GlobalExceptionHandler])
class TransactionControllerPaginationSpec extends Specification {

    @Autowired
    MockMvc mockMvc

    @SpringBean
    TransactionHistoryService service = Mock()

    @Unroll
    def "invalid pagination query returns 400 without calling service: #query"() {
        when:
        def response = mockMvc.perform(get("/accounts/PLN-1/transactions?${query}"))

        then:
        0 * service._
        response.andExpect(status().isBadRequest())
                .andExpect(jsonPath('$.errorCode').value("INVALID_REQUEST"))

        where:
        query << [
                "page=-1",
                "size=0",
                "size=101",
                "sortBy=owner",
                "direction=SIDEWAYS"
        ]
    }
}