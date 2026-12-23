package com.voxai.cc.command;

import com.voxai.cc.cache.CacheService;
import com.voxai.cc.fs.FsListen;
import com.voxai.core.po.CallInfo;
import com.voxai.core.po.DeviceInfo;
import com.voxai.core.po.GroupInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiSessionHandlerTest {
    private final CacheService cache = mock(CacheService.class);
    private final FsListen fs = mock(FsListen.class);
    private final GroupHandler groups = mock(GroupHandler.class);
    private final RedisTemplate redis = mock(RedisTemplate.class);
    private final ValueOperations values = mock(ValueOperations.class);
    private final CallInfo call = new CallInfo();
    private final GroupInfo group = new GroupInfo();
    private final Map<String, Object> event = new HashMap<>();
    private AiSessionHandler handler;

    @BeforeEach void setup() {
        handler = new AiSessionHandler(null, cache, fs, groups, redis, "http://localhost",
                "test", "localhost", false, 1);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get("AI_SESSION_CALL:s")).thenReturn("99");
        when(cache.getCallInfo(99L)).thenReturn(call);
        call.setCallId(99L);
        call.setCompanyId(7L);
        call.setMediaHost("fs");
        DeviceInfo leg = new DeviceInfo();
        leg.setDeviceId("customer");
        call.getDeviceInfoMap().put("customer", leg);
        call.getProcessData().put("aiSessionId", "s");
        call.getProcessData().put("aiDeviceId", "customer");
        call.getProcessData().put("aiFallbackGroupId", 22L);
        group.setId(22L);
        group.setCompanyId(7L);
        group.setStatus(1);
        when(cache.getGroupInfo(22L)).thenReturn(group);
        event.put("sessionId", "s");
        event.put("eventId", "e");
        event.put("type", "session.closed");
        event.put("data", Collections.singletonMap("reason", "media_timeout"));
    }

    @Test void timeoutRoutesOnceEvenIfStopFails() {
        when(fs.sendApiCommand("fs", "earshot", "customer stop")).thenThrow(new IllegalStateException());
        handler.handleEvent(event);
        handler.handleEvent(event);
        verify(groups).hander(call, group, "customer");
        verify(redis).delete("AI_SESSION_CALL:s");
        assertTrue(call.getProcessData().isEmpty());
    }

    @Test void normalCloseOnlyClearsSession() {
        event.put("data", Collections.singletonMap("reason", "closed"));
        handler.handleEvent(event);
        verifyNoInteractions(groups, fs);
        assertTrue(call.getProcessData().isEmpty());
    }

    @Test void lateTimeoutCannotRedirectEndedCall() {
        call.setEndTime(100L);
        handler.handleEvent(event);
        verifyNoInteractions(groups, fs);
    }

    @Test void disabledGroupIsRejected() {
        group.setStatus(0);
        handler.handleEvent(event);
        verifyNoInteractions(groups);
        verify(fs).hangupCall("fs", 99L, "customer");
    }

    @Test void otherCompanyGroupIsRejected() {
        group.setCompanyId(8L);
        handler.handleEvent(event);
        verifyNoInteractions(groups);
        verify(fs).hangupCall("fs", 99L, "customer");
    }

    @Test void callbackRequiresTokenAndDeduplicatesRetries() {
        AiSessionHandler target = mock(AiSessionHandler.class);
        AiSessionEventController controller = new AiSessionEventController("test", redis, target);
        when(values.setIfAbsent("AI_EVENT:e", "1", 7, TimeUnit.DAYS)).thenReturn(true, false);
        assertEquals(401, controller.receive("", event).getStatusCodeValue());
        assertEquals(202, controller.receive("Bearer test", event).getStatusCodeValue());
        assertEquals(200, controller.receive("Bearer test", event).getStatusCodeValue());
        verify(target).handleEvent(event);
    }
}
