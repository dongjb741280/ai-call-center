package com.voxai.cc.command;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/internal/ai/events")
public class AiSessionEventController {
    private final String token;
    private final RedisTemplate redis;
    private final AiSessionHandler sessions;

    public AiSessionEventController(@Value("${intellicall.eventToken:}") String token,
                                    @Qualifier("redisTemplate") RedisTemplate redis,
                                    AiSessionHandler sessions) {
        this.token = token;
        this.redis = redis;
        this.sessions = sessions;
    }

    @PostMapping
    public ResponseEntity<Void> receive(@RequestHeader(value = "Authorization", defaultValue = "") String authorization,
                                        @RequestBody Map<String, Object> event) {
        if (token.isEmpty() || !MessageDigest.isEqual(
                authorization.getBytes(StandardCharsets.UTF_8),
                ("Bearer " + token).getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Object rawId = event.get("eventId");
        Object rawType = event.get("type");
        if (!(rawId instanceof String) || ((String) rawId).length() > 64 || !(rawType instanceof String)) {
            return ResponseEntity.badRequest().build();
        }
        String id = (String) rawId;
        Boolean fresh = redis.opsForValue().setIfAbsent("AI_EVENT:" + id, "1", 7, TimeUnit.DAYS);
        if (Boolean.FALSE.equals(fresh)) return ResponseEntity.ok().build();
        try {
            sessions.handleEvent(event);
            return ResponseEntity.accepted().build();
        } catch (Exception e) {
            redis.delete("AI_EVENT:" + id);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
    }
}
