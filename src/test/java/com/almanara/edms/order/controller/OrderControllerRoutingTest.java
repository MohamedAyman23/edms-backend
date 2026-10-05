package com.almanara.edms.order.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.almanara.edms.common.dto.PageResponse;
import com.almanara.edms.common.exception.ResourceNotFoundException;
import com.almanara.edms.common.web.GlobalExceptionHandler;
import com.almanara.edms.order.dto.OrderResponse;
import com.almanara.edms.order.service.OrderService;

/**
 * B1: "/{id}" and "/{orderNumber}" were the same pattern, so every GET /orders/{x} was ambiguous.
 * The order-number lookup now lives under /by-number/{orderNumber}.
 */
class OrderControllerRoutingTest {

    private final OrderService service = mock(OrderService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new OrderController(service))
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build();
    }

    @Test
    void getByUuidGoesToFindById() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.findById(id)).thenReturn(order(id, "ORD-26-10-001"));

        mvc.perform(get("/api/v1/orders/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderNumber").value("ORD-26-10-001"));

        verify(service).findById(id);
        verify(service, never()).findByOrderNumber(any());
    }

    @Test
    void unknownOrdersAreHttp404() throws Exception {
        UUID id = UUID.randomUUID();
        when(service.findById(id)).thenThrow(new ResourceNotFoundException("Order not found: " + id));
        when(service.findByOrderNumber("ORD-26-10-999"))
                .thenThrow(new ResourceNotFoundException("Order not found: ORD-26-10-999"));
        MockMvc withAdvice = MockMvcBuilders.standaloneSetup(new OrderController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        withAdvice.perform(get("/api/v1/orders/" + id)).andExpect(status().isNotFound());
        withAdvice.perform(get("/api/v1/orders/by-number/ORD-26-10-999")).andExpect(status().isNotFound());
    }

    @Test
    void getByOrderNumberGoesToFindByOrderNumber() throws Exception {
        when(service.findByOrderNumber("ORD-26-10-001")).thenReturn(order(UUID.randomUUID(), "ORD-26-10-001"));

        mvc.perform(get("/api/v1/orders/by-number/ORD-26-10-001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderNumber").value("ORD-26-10-001"));

        verify(service).findByOrderNumber("ORD-26-10-001");
        verify(service, never()).findById(any());
    }

    @Test
    void deletedIsNotCapturedByThePathVariableRoute() throws Exception {
        when(service.findAllDeleted(any(), any(), any()))
                .thenReturn(new PageResponse<OrderResponse>(List.of(), 0, 20, 0, 0, true));

        mvc.perform(get("/api/v1/orders/deleted"))
                .andExpect(status().isOk());

        verify(service).findAllDeleted(any(), any(), any());
        verify(service, never()).findById(any());
    }

    @Test
    void postWithCustomerStillResolves() throws Exception {
        when(service.createWithCustomer(any())).thenReturn(order(UUID.randomUUID(), "ORD-26-10-002"));

        mvc.perform(post("/api/v1/orders/with-customer").contentType(MediaType.APPLICATION_JSON)
                .content("{\"customer\":{\"companyName\":\"Acme\"},\"order\":{\"customerId\":\""
                        + UUID.randomUUID() + "\",\"orderType\":\"PURCHASE\",\"currency\":\"USD\"}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.orderNumber").value("ORD-26-10-002"));

        verify(service).createWithCustomer(any());
    }

    private static OrderResponse order(UUID id, String orderNumber) {
        return new OrderResponse(id, orderNumber, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, true, null, null, null, null);
    }
}
