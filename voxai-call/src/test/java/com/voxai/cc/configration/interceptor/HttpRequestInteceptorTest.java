package com.voxai.cc.configration.interceptor;

import com.voxai.cc.cache.CacheService;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class HttpRequestInteceptorTest {

    private final HttpRequestInteceptor interceptor = new HttpRequestInteceptor(
            mock(CacheService.class), mock(ApplicationContext.class));

    @Test
    void optionsPreflightDoesNotRequireToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", "/cti/call/makeCall");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(request, response, new Object()));
        assertEquals(200, response.getStatus());
    }

    @Test
    void postStillRequiresToken() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/cti/call/makeCall");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertFalse(interceptor.preHandle(request, response, new Object()));
        assertEquals(401, response.getStatus());
    }
}
