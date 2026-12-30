package com.voxai.cc.command;

import com.voxai.cc.cache.CacheService;
import com.voxai.cc.fs.FsListen;
import com.voxai.core.po.GroupInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import com.voxai.core.esl.transport.message.EslMessage;
import com.voxai.core.po.CallInfo;
import com.voxai.core.po.DeviceInfo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;

@Component
public class AiSessionHandler {
    private final Logger logger = LoggerFactory.getLogger(AiSessionHandler.class);
    private static final String SESSION_KEY = "aiSessionId";
    private static final String FALLBACK_KEY = "aiFallbackGroupId";
    private static final String DEVICE_KEY = "aiDeviceId";
    private static final String SESSION_CALL_PREFIX = "AI_SESSION_CALL:";

    private final JdbcTemplate db;
    private final CacheService cacheService;
    private final FsListen fsListen;
    private final GroupHandler groupHandler;
    private final RedisTemplate redisTemplate;
    private final RestTemplate engine;
    private final String apiUrl;
    private final String token;
    private final Set<String> mediaHosts;
    private final boolean allowInsecure;
    private final long platformCompanyId;

    public AiSessionHandler(JdbcTemplate db, CacheService cacheService, FsListen fsListen,
            GroupHandler groupHandler, RedisTemplate redisTemplate,
            @Value("${intellicall.apiUrl:http://127.0.0.1:8088}") String apiUrl,
            @Value("${intellicall.token:}") String token,
            @Value("${intellicall.media.allowedHosts:127.0.0.1,localhost}") String mediaHosts,
            @Value("${intellicall.media.allowInsecure:false}") boolean allowInsecure,
            @Value("${intellicall.platformCompanyId:1}") long platformCompanyId) {
        this.db = db;
        this.cacheService = cacheService;
        this.fsListen = fsListen;
        this.groupHandler = groupHandler;
        this.redisTemplate = redisTemplate;
        this.apiUrl = apiUrl.replaceAll("/+$", "");
        this.token = token;
        this.mediaHosts = new HashSet<>();
        for (String host : mediaHosts.split(",")) if (StringUtils.isNotBlank(host)) this.mediaHosts.add(host.trim().toLowerCase(Locale.ROOT));
        this.allowInsecure = allowInsecure;
        this.platformCompanyId = platformCompanyId;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(5000);
        this.engine = new RestTemplate(factory);
    }

    @Value("${intellicall.externalVdns:}")
    private String externalVdns = "";

    private boolean externalMediaConnected(CallInfo call, DeviceInfo device) {
        if (!Objects.equals(call.getCompanyId(), platformCompanyId)
                || StringUtils.isBlank(call.getCallerDisplay())
                || !Arrays.asList(externalVdns.split(",")).contains(call.getCallerDisplay())) {
            return false;
        }
        // The standalone orchestrator also receives CHANNEL_ANSWER, asynchronously.
        try {
            for (int attempt = 0; attempt < 5; attempt++) {
                if (attempt > 0) Thread.sleep(100);
                EslMessage status = fsListen.sendApiCommand(call.getMediaHost(), "earshot",
                        device.getDeviceId() + " status");
                String body = String.join("", status.getBodyLines()).trim();
                if (body.startsWith("{") && Integer.valueOf(1).equals(
                        com.alibaba.fastjson.JSON.parseObject(body).getInteger("ws_connected"))) {
                    return true;
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            logger.warn("Earshot status unavailable callId:{}", call.getCallId());
        }
        return false;
    }

    public void start(CallInfo call, DeviceInfo device, String botReference, String fallbackValue) {
        if (externalMediaConnected(call, device)) {
            // Earshot replaces outgoing frames. A parked leg needs a playback source.
            fsListen.playfile(call.getMediaHost(), device.getDeviceId(), "silence_stream://-1");
            logger.info("External AI media connected callId:{}", call.getCallId());
            return;
        }
        if (StringUtils.isBlank(token)) {
            logger.error("AI route unavailable, engine token is not configured callId:{}", call.getCallId());
            fallback(call, device, fallbackValue);
            return;
        }
        String[] ref = botReference == null ? new String[0] : botReference.split("@", -1);
        if (ref.length != 2 || !ref[0].matches("[0-9a-fA-F-]{36}")) {
            fallback(call, device, fallbackValue);
            return;
        }
        final int version;
        final long fallbackId;
        try {
            version = Integer.parseInt(ref[1]);
            fallbackId = Long.parseLong(fallbackValue);
            if (version < 1 || fallbackId < 1) throw new NumberFormatException();
        } catch (Exception e) {
            fallback(call, device, fallbackValue);
            return;
        }
        try {
            Map<String, Object> snapshot = db.queryForMap(
                    "SELECT name,prompt,greeting FROM cc_ai_bot_release WHERE company_id=? AND bot_id=? AND release_no=?",
                    platformCompanyId, ref[0], version);
            String digest = digest(ref[0], version, snapshot);
            Map<String, Object> payload = new HashMap<>();
            payload.put("companyId", String.valueOf(call.getCompanyId()));
            payload.put("callId", String.valueOf(call.getCallId()));
            payload.put("deviceId", device.getDeviceId());
            payload.put("attemptId", call.getCallId() + "-" + UUID.randomUUID());
            payload.put("botId", ref[0]);
            payload.put("name", snapshot.get("name"));
            payload.put("version", version);
            payload.put("digest", digest);
            payload.put("prompt", snapshot.get("prompt"));
            payload.put("greeting", snapshot.get("greeting"));
            payload.put("allowedActions", Arrays.asList("transfer", "end"));

            HttpHeaders headers = new HttpHeaders();
            headers.setBearerAuth(token);
            headers.setContentType(MediaType.APPLICATION_JSON);
            Map response = engine.postForObject(apiUrl + "/v1/sessions",
                    new HttpEntity<>(payload, headers), Map.class);
            if (response == null || !(response.get("sessionId") instanceof String)
                    || !(response.get("mediaUrl") instanceof String)) throw new IllegalStateException("Invalid engine response");
            String sessionId = (String) response.get("sessionId");
            String mediaUrl = (String) response.get("mediaUrl");
            validateMediaUrl(mediaUrl);

            call.getProcessData().put(SESSION_KEY, sessionId);
            call.getProcessData().put(FALLBACK_KEY, fallbackId);
            call.getProcessData().put(DEVICE_KEY, device.getDeviceId());
            cacheService.addCallInfo(call);
            redisTemplate.opsForValue().set(SESSION_CALL_PREFIX + sessionId,
                    String.valueOf(call.getCallId()), 6, TimeUnit.HOURS);

            String args = device.getDeviceId() + " start " + mediaUrl
                    + " codec=l16 rate=16000 proto=native vad=on vad_barge=on";
            EslMessage result = fsListen.sendApiCommand(call.getMediaHost(), "earshot", args);
            String body = String.join(" ", result.getBodyLines());
            if (!body.startsWith("+OK")) throw new IllegalStateException("FreeSWITCH rejected AI media");
            logger.info("AI media started callId:{} bot:{} version:{}", call.getCallId(), ref[0], version);
        } catch (Exception e) {
            logger.error("AI session start failed callId:{} errorType:{}", call.getCallId(),
                    e.getClass().getSimpleName());
            fallback(call, device, fallbackValue);
        }
    }

    private void validateMediaUrl(String value) {
        URI uri = URI.create(value);
        boolean secure = "wss".equalsIgnoreCase(uri.getScheme());
        boolean local = "ws".equalsIgnoreCase(uri.getScheme()) && allowInsecure
                && ("localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost()));
        if ((!secure && !local) || uri.getHost() == null || !mediaHosts.contains(uri.getHost().toLowerCase(Locale.ROOT))
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || uri.getPath() == null || !uri.getPath().matches("/m/[A-Za-z0-9_-]{32,}")) {
            throw new IllegalArgumentException("Untrusted AI media URL");
        }
    }

    private String digest(String id, int version, Map<String, Object> snapshot) throws Exception {
        String value = id + "\n" + version + "\n" + snapshot.get("name") + "\n"
                + snapshot.get("greeting") + "\n" + snapshot.get("prompt");
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder("sha256:");
        for (byte b : bytes) out.append(String.format("%02x", b));
        return out.toString();
    }

    private void fallback(CallInfo call, DeviceInfo device, String groupValue) {
        Object session = call.getProcessData().get(SESSION_KEY);
        if (session instanceof String) closeSession(call);
        call.getProcessData().remove(SESSION_KEY);
        call.getProcessData().remove(FALLBACK_KEY);
        call.getProcessData().remove(DEVICE_KEY);
        cacheService.addCallInfo(call);
        try {
            long groupId = Long.parseLong(groupValue);
            GroupInfo group = cacheService.getGroupInfo(groupId);
            if (group != null && Integer.valueOf(1).equals(group.getStatus())
                    && call.getCompanyId() != null && call.getCompanyId().equals(group.getCompanyId())) {
                call.setGroupId(group.getId());
                cacheService.addCallInfo(call);
                groupHandler.hander(call, group, device.getDeviceId());
                return;
            }
        } catch (Exception e) {
            logger.warn("AI fallback group unavailable callId:{}", call.getCallId());
        }
        fsListen.hangupCall(call.getMediaHost(), call.getCallId(), device.getDeviceId());
    }

    public void handleEvent(Map<String, Object> event) {
        Object id = event.get("sessionId");
        Object type = event.get("type");
        if (!(id instanceof String) || !(type instanceof String)) return;
        String sessionId = (String) id;
        Object rawCallId = redisTemplate.opsForValue().get(SESSION_CALL_PREFIX + sessionId);
        if (rawCallId == null) return;
        CallInfo call;
        try {
            call = cacheService.getCallInfo(Long.valueOf(rawCallId.toString()));
        } catch (NumberFormatException e) {
            return;
        }
        if (call == null || !sessionId.equals(String.valueOf(call.getProcessData().get(SESSION_KEY)))) return;
        String kind = (String) type;
        Object data = event.get("data");
        boolean mediaTimeout = "session.closed".equals(kind) && data instanceof Map
                && "media_timeout".equals(((Map<?, ?>) data).get("reason"));
        if (mediaTimeout || "transfer.requested".equals(kind) || "session.failed".equals(kind)
                || "media.disconnected".equals(kind)) {
            DeviceInfo device = call.getDeviceInfoMap().get(String.valueOf(call.getProcessData().get(DEVICE_KEY)));
            if (device == null || device.getEndTime() != null || call.getEndTime() != null) return;
            if (mediaTimeout) {
                // The engine has already removed this session. Avoid a nested DELETE callback.
                redisTemplate.delete(SESSION_CALL_PREFIX + sessionId);
                call.getProcessData().remove(SESSION_KEY);
            }
            try {
                fsListen.sendApiCommand(call.getMediaHost(), "earshot", device.getDeviceId() + " stop");
            } catch (Exception e) {
                logger.warn("Unable to stop AI media callId:{}", call.getCallId());
            }
            fallback(call, device, String.valueOf(call.getProcessData().get(FALLBACK_KEY)));
        } else if ("end.requested".equals(kind)) {
            DeviceInfo device = call.getDeviceInfoMap().get(String.valueOf(call.getProcessData().get(DEVICE_KEY)));
            if (device != null && device.getEndTime() == null && call.getEndTime() == null) fsListen.hangupCall(call.getMediaHost(), call.getCallId(), device.getDeviceId());
        } else if ("session.closed".equals(kind)) {
            redisTemplate.delete(SESSION_CALL_PREFIX + sessionId);
            call.getProcessData().remove(SESSION_KEY);
            call.getProcessData().remove(FALLBACK_KEY);
            call.getProcessData().remove(DEVICE_KEY);
            cacheService.addCallInfo(call);
        }
    }

    public void closeSession(CallInfo call) {
        Object raw = call.getProcessData().get(SESSION_KEY);
        if (!(raw instanceof String)) return;
        String sessionId = (String) raw;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setBearerAuth(token);
            engine.exchange(apiUrl + "/v1/sessions/" + sessionId, HttpMethod.DELETE,
                    new HttpEntity<Void>(headers), Void.class);
        } catch (Exception e) {
            logger.warn("Unable to close AI session callId:{}", call.getCallId());
        } finally {
            redisTemplate.delete(SESSION_CALL_PREFIX + sessionId);
        }
    }
}
