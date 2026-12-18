package com.markseal.common;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.markseal.IntegrationTest;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@AutoConfigureMockMvc
class LoginThrottleWebTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;
    @Value("${markseal.login.max-failures}")
    int maxFailures;

    /** A fresh address per test, since the throttle is shared by the whole application context. */
    private static RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    /** A sign-in form post from the given client address. */
    private static MockHttpServletRequestBuilder signIn(String address, String password) {
        return post("/login").param("username", ADMIN_USERNAME).param("password", password)
                .with(csrf()).with(from(address));
    }

    private static String newAddress() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        return "10." + r.nextInt(256) + "." + r.nextInt(256) + "." + r.nextInt(1, 255);
    }

    @Test
    void tooManyFailuresBlockEvenTheRightPasswordFromThatAddressOnly() throws Exception {
        String attacker = newAddress();
        for (int i = 0; i < maxFailures; i++) {
            mvc.perform(signIn(attacker, "guess " + i))
                    .andExpect(redirectedUrl("/login?error"))
                    .andExpect(unauthenticated());
        }
        mvc.perform(signIn(attacker, ADMIN_PASSWORD))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(unauthenticated());

        mvc.perform(signIn(newAddress(), ADMIN_PASSWORD))
                .andExpect(redirectedUrl("/admin"))
                .andExpect(authenticated());
    }

    @Test
    void aSuccessfulSignInResetsTheCount() throws Exception {
        String admin = newAddress();
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < maxFailures - 1; i++) {
                mvc.perform(signIn(admin, "typo"))
                        .andExpect(unauthenticated());
            }
            mvc.perform(signIn(admin, ADMIN_PASSWORD))
                    .andExpect(authenticated());
        }
    }

    @Test
    void securityHeadersAreSent() throws Exception {
        mvc.perform(get("/"))
                .andExpect(header().string("Permissions-Policy", containsString("camera=()")))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")));
    }
}
