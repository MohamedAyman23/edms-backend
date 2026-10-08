package com.almanara.edms.order.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.almanara.edms.order.service.OrderService;

/**
 * B8: the new-customer operation must not require order.customerId, while create-for-existing-customer and update
 * still do, and the rest of the validation is unchanged.
 */
class OrderControllerCustomerIdValidationTest {

    private static final String CUSTOMER = "\"customer\":{\"companyName\":\"Acme\"}";

    private final OrderService service = mock(OrderService.class);
    private final UUID customerId = UUID.randomUUID();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new OrderController(service))
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();
    }

    // ---------------------------------------------------------------- new customer: customerId optional

    @Test
    void withCustomerAcceptsAnOrderWithoutCustomerId() throws Exception {
        mvc.perform(json(post("/api/v1/orders/with-customer"),
                "{" + CUSTOMER + ",\"order\":{\"orderType\":\"PURCHASE\",\"currency\":\"USD\"}}"))
                .andExpect(status().isCreated());

        verify(service).createWithCustomer(any());
    }

    @Test
    void withCustomerStillRejectsAMissingOrderPart() throws Exception {
        mvc.perform(json(post("/api/v1/orders/with-customer"), "{" + CUSTOMER + "}"))
                .andExpect(status().isBadRequest());

        verify(service, never()).createWithCustomer(any());
    }

    @Test
    void withCustomerStillRejectsAnInvalidOrderField() throws Exception {
        mvc.perform(json(post("/api/v1/orders/with-customer"),
                "{" + CUSTOMER + ",\"order\":{\"currency\":\"USD\"}}")) // no orderType
                .andExpect(status().isBadRequest());

        verify(service, never()).createWithCustomer(any());
    }

    @Test
    void withCustomerStillRejectsAnInvalidCustomerPart() throws Exception {
        mvc.perform(json(post("/api/v1/orders/with-customer"),
                "{\"customer\":{},\"order\":{\"orderType\":\"PURCHASE\"}}")) // no companyName
                .andExpect(status().isBadRequest());

        verify(service, never()).createWithCustomer(any());
    }

    // ---------------------------------------------------------------- normal create: customerId required

    @Test
    void createForAnExistingCustomerStillRequiresCustomerId() throws Exception {
        mvc.perform(json(post("/api/v1/orders"), "{\"orderType\":\"PURCHASE\",\"currency\":\"USD\"}"))
                .andExpect(status().isBadRequest());
        verify(service, never()).create(any());

        mvc.perform(json(post("/api/v1/orders"), orderWithCustomerId()))
                .andExpect(status().isCreated());
        verify(service).create(any());
    }

    // ---------------------------------------------------------------- update: customerId required

    @Test
    void updateStillRequiresCustomerId() throws Exception {
        UUID id = UUID.randomUUID();

        mvc.perform(json(put("/api/v1/orders/" + id), "{\"orderType\":\"PURCHASE\",\"currency\":\"USD\"}"))
                .andExpect(status().isBadRequest());
        verify(service, never()).update(any(), any());

        mvc.perform(json(put("/api/v1/orders/" + id), orderWithCustomerId()))
                .andExpect(status().isOk());
        verify(service).update(any(), any());
    }

    // ---------------------------------------------------------------- existing validation remains

    @Test
    void createAndUpdateStillEnforceTheOtherConstraints() throws Exception {
        String noOrderType = "{\"customerId\":\"" + customerId + "\",\"currency\":\"USD\"}";

        mvc.perform(json(post("/api/v1/orders"), noOrderType)).andExpect(status().isBadRequest());
        mvc.perform(json(put("/api/v1/orders/" + UUID.randomUUID()), noOrderType))
                .andExpect(status().isBadRequest());
    }

    private String orderWithCustomerId() {
        return "{\"customerId\":\"" + customerId + "\",\"orderType\":\"PURCHASE\",\"currency\":\"USD\"}";
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String body) {
        return builder.contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
