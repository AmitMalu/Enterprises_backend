package com.scs.admin.config;

import com.scs.admin.service.impl.EmployeeSessionGuard;
import com.scs.admin.util.AESEncryptionUtil;
import com.scs.admin.util.TokenPayload;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.spec.IvParameterSpec;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The token checks in AESFilter: expiry, the hierarchy id bound into the token, and the employee session guard. */
class AESFilterTest {

    private static final String SECRET = "test-base-secret";
    private static final int ITERATIONS = 1000;
    private static final int KEY_LENGTH = 256;

    private final AESEncryptionUtil aes = new AESEncryptionUtil();
    private AESFilter filter;
    private EmployeeSessionGuard guard;

    @BeforeEach
    void setUp() {
        filter = new AESFilter();
        guard = mock(EmployeeSessionGuard.class);
        ReflectionTestUtils.setField(filter, "baseSecret", SECRET);
        ReflectionTestUtils.setField(filter, "iterations", ITERATIONS);
        ReflectionTestUtils.setField(filter, "keyLength", KEY_LENGTH);
        ReflectionTestUtils.setField(filter, "aesEncryptionUtil", aes);
        ReflectionTestUtils.setField(filter, "allowLegacyToken", true);
        ReflectionTestUtils.setField(filter, "employeeSessionGuard", guard);
    }

    /** prefix is the plain-text hierarchy id in the header; the payload is what is encrypted inside. */
    private String token(String prefix, String payload) throws Exception {
        String salt = aes.generateRandomSalt();
        IvParameterSpec iv = aes.generateIv();
        byte[] key = aes.deriveKey(SECRET, Base64.getDecoder().decode(salt), ITERATIONS, KEY_LENGTH);
        return prefix + "|" + salt + "|" + Base64.getEncoder().encodeToString(iv.getIV()) + "|" + aes.encrypt(payload, key, iv);
    }

    private static long future() {
        return System.currentTimeMillis() + 3_600_000L;
    }

    private MockHttpServletResponse call(String token, MockHttpServletRequest request, MockFilterChain chain) throws Exception {
        request.setRequestURI("/api/employees");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    @Test
    void aTokenWhoseHierarchyIdMatchesThePrefixPassesAndIsMarkedAsBound() throws Exception {
        String token = token("SCS-AD-001", TokenPayload.build(System.currentTimeMillis(), future(), "9876543210", "SCS-AD-001"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call(token, request, chain);

        assertEquals(200, response.getStatus());
        assertNotNull(chain.getRequest(), "the request should have continued down the chain");
        assertEquals(Boolean.TRUE, request.getAttribute(TokenPayload.BOUND_REQUEST_ATTRIBUTE));
    }

    @Test
    void aChangedPrefixIsRefused() throws Exception {
        // a retailer's token with the prefix edited to the SuperAdmin id
        String token = token("SCS-SA-001", TokenPayload.build(System.currentTimeMillis(), future(), "9876543210", "ABC-RT-001"));
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call(token, new MockHttpServletRequest(), chain);

        assertEquals(401, response.getStatus());
        assertNull(chain.getRequest());
    }

    @Test
    void aLegacyTokenStillWorksWhileAllowedButIsNotMarkedAsBound() throws Exception {
        String token = token("SCS-AD-001", System.currentTimeMillis() + "/" + future() + "/9876543210");
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call(token, request, chain);

        assertEquals(200, response.getStatus());
        assertNotNull(chain.getRequest());
        assertEquals(Boolean.FALSE, request.getAttribute(TokenPayload.BOUND_REQUEST_ATTRIBUTE));
    }

    @Test
    void aLegacyTokenIsRefusedOnceLegacyTokensAreSwitchedOff() throws Exception {
        ReflectionTestUtils.setField(filter, "allowLegacyToken", false);
        String token = token("SCS-AD-001", System.currentTimeMillis() + "/" + future() + "/9876543210");
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call(token, new MockHttpServletRequest(), chain);

        assertEquals(401, response.getStatus());
        assertNull(chain.getRequest());
    }

    @Test
    void anExpiredTokenIsRefused() throws Exception {
        long past = System.currentTimeMillis() - 1000;
        String token = token("SCS-AD-001", TokenPayload.build(past - 3_600_000L, past, "9876543210", "SCS-AD-001"));
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call(token, new MockHttpServletRequest(), chain);

        assertEquals(401, response.getStatus());
        assertNull(chain.getRequest());
    }

    @Test
    void anEmployeeOutsideTheirShiftIsRefusedWithTheMessage() throws Exception {
        when(guard.denialReason("AD-AU-001")).thenReturn("Login is not allowed outside your shift (Morning 09:00-18:00).");
        String token = token("AD-AU-001", TokenPayload.build(System.currentTimeMillis(), future(), "9876543210", "AD-AU-001"));
        MockFilterChain chain = new MockFilterChain();

        MockHttpServletResponse response = call(token, new MockHttpServletRequest(), chain);

        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("outside your shift"));
        assertNull(chain.getRequest());
    }

    @Test
    void aGarbageTokenIsRefused() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = call("not-a-token", new MockHttpServletRequest(), chain);
        assertEquals(401, response.getStatus());
        assertNull(chain.getRequest());
    }
}
