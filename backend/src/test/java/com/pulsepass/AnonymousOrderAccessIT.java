package com.pulsepass;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest @AutoConfigureMockMvc
class AnonymousOrderAccessIT {
    @DynamicPropertySource static void database(DynamicPropertyRegistry registry) throws Exception {PurchaseIT.database(registry);}
    @Autowired MockMvc mvc;
    @Test void defaultRejectsUnauthenticatedAccess() throws Exception {
        mvc.perform(post("/api/v1/purchases").header("Idempotency-Key","key").header("X-User-Id","1").contentType(MediaType.APPLICATION_JSON).content("{\"userId\":1,\"ticketTypeId\":1}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/orders/1").header("X-User-Id","1")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/orders/1/cancel").header("X-User-Id","1").contentType(MediaType.APPLICATION_JSON).content("{\"userId\":1}")).andExpect(status().isUnauthorized());
    }
}
