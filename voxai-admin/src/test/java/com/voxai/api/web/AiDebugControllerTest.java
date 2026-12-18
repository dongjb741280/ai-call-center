package com.voxai.api.web;

import com.voxai.core.entity.AdminUser;
import com.voxai.core.po.CommonResponse;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;

class AiDebugControllerTest {
    @Test
    void onlyPlatformCanSendWhitelistedFields() {
        AdminUser user = new AdminUser();
        AiDebugController controller = new AiDebugController("http://engine", "test") {
            @Override public AdminUser adminAccountInfo() { return user; }
        };
        Map<String,String> input = new HashMap<>();
        input.put("text", "hello");
        input.put("companyId", "1");
        user.setCompanyId(2L);
        assertEquals(403, controller.debug("chat", input).getCode());
        user.setCompanyId(1L);
        assertEquals(400, controller.debug("asr", input).getCode());
        MockRestServiceServer server = MockRestServiceServer.bindTo(
                (RestTemplate) ReflectionTestUtils.getField(controller, "client")).build();
        server.expect(requestTo("http://engine/v1/chat"))
                .andExpect(header("Authorization", "Bearer test"))
                .andExpect(content().json("{\"text\":\"hello\"}", true))
                .andRespond(withSuccess("{\"text\":\"ok\"}", APPLICATION_JSON));
        CommonResponse<Map> response = controller.debug("chat", input);
        assertEquals("ok", response.getData().get("text"));
        server.verify();
    }

    @Test
    void statusHandlesOfflineAndInvalidCredentials() {
        AdminUser user = new AdminUser();
        AiDebugController controller = new AiDebugController("http://engine", "test") {
            @Override public AdminUser adminAccountInfo() { return user; }
        };
        user.setCompanyId(2L);
        assertEquals(403, controller.capabilities().getCode());
        user.setCompanyId(1L);
        MockRestServiceServer server = MockRestServiceServer.bindTo(
                (RestTemplate) ReflectionTestUtils.getField(controller, "statusClient")).build();
        String url = "http://engine/v1/capabilities";
        server.expect(requestTo(url)).andRespond(request -> { throw new java.io.IOException(); });
        server.expect(requestTo(url)).andRespond(withStatus(org.springframework.http.HttpStatus.UNAUTHORIZED));
        server.expect(requestTo(url)).andRespond(withSuccess("{}", APPLICATION_JSON));
        server.expect(requestTo(url)).andExpect(header("Authorization", "Bearer test"))
                .andRespond(withSuccess("{\"version\":1,\"models\":{}}", APPLICATION_JSON));
        assertEquals(503, controller.capabilities().getCode());
        assertEquals(401, controller.capabilities().getCode());
        assertEquals(502, controller.capabilities().getCode());
        assertEquals(0, controller.capabilities().getCode());
        server.verify();
    }
}
