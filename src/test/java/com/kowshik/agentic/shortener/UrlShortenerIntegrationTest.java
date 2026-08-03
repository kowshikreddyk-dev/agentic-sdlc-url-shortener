package com.kowshik.agentic.shortener;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Full-slice tests: create → redirect → analytics → error contracts, over H2. */
@SpringBootTest(properties = {
        "shortener.rate-limit-capacity=1000",
        "shortener.rate-limit-refill-per-second=1000"
})
@AutoConfigureMockMvc
class UrlShortenerIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    @Test
    void createRedirectAndAnalyticsFlow() throws Exception {
        MvcResult created = mvc.perform(post("/api/v1/links")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/landing?x=1\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").isNotEmpty())
                .andExpect(jsonPath("$.shortUrl").isNotEmpty())
                .andReturn();
        JsonNode body = mapper.readTree(created.getResponse().getContentAsString());
        String code = body.get("code").asText();

        mvc.perform(get("/r/" + code))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "https://example.com/landing?x=1"));

        MvcResult analytics = mvc.perform(get("/api/v1/analytics/" + code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalClicks").value(1))
                .andExpect(jsonPath("$.expired").value(false))
                .andReturn();
        JsonNode stats = mapper.readTree(analytics.getResponse().getContentAsString());
        assertEquals(code, stats.get("code").asText());
    }

    @Test
    void expiredLinkReturns410Gone() throws Exception {
        MvcResult created = mvc.perform(post("/api/v1/links")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://example.com/x\",\"ttlSeconds\":1}"))
                .andExpect(status().isCreated()).andReturn();
        String code = mapper.readTree(created.getResponse().getContentAsString()).get("code").asText();
        Thread.sleep(1200);
        mvc.perform(get("/r/" + code)).andExpect(status().isGone());
    }

    @Test
    void unknownCodeReturns404() throws Exception {
        mvc.perform(get("/r/zzzzzz")).andExpect(status().isNotFound());
    }

    @Test
    void invalidUrlReturns400() throws Exception {
        mvc.perform(post("/api/v1/links")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"javascript:alert(1)\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/links")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"\"}"))
                .andExpect(status().isBadRequest());
    }
}
