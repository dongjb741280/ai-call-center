package com.voxai.api.web;

import com.voxai.core.po.CommonResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;

import java.util.Collections;
import java.util.Map;

@RestController
@RequestMapping("admin/engine/debug")
public class AiDebugController extends BaseController {
    private final RestTemplate client;
    private final RestTemplate statusClient;
    private final String endpoint;
    private final String token;

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate drafts;

    public AiDebugController(@Value("${intellicall.url:http://127.0.0.1:8088}") String endpoint,
                             @Value("${intellicall.token:}") String token) {
        this.endpoint = endpoint;
        this.token = token;
        client = buildClient(180000);
        statusClient = buildClient(3000);
    }

    private static RestTemplate buildClient(int timeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(timeout);
        return new RestTemplate(factory);
    }

    private CommonResponse<Map> checkAccess() {
        if (!Long.valueOf(1L).equals(adminAccountInfo().getCompanyId())) {
            return new CommonResponse<>(403, "仅平台管理员可调试", null);
        }
        if (token.trim().isEmpty()) {
            return new CommonResponse<>(503, "未配置 IntelliCall-Pro 服务令牌", null);
        }
        return null;
    }

    @GetMapping("/capabilities")
    public CommonResponse<Map> capabilities() {
        CommonResponse<Map> error = checkAccess();
        if (error != null) return error;
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        try {
            Map body = statusClient.exchange(endpoint + "/v1/capabilities", HttpMethod.GET,
                    new HttpEntity<Void>(headers), Map.class).getBody();
            if (body == null || !Integer.valueOf(1).equals(body.get("version"))
                    || !(body.get("models") instanceof Map)) {
                return new CommonResponse<>(502, "引擎协议不兼容", null);
            }
            return new CommonResponse<>(body);
        } catch (HttpClientErrorException.Unauthorized e) {
            return new CommonResponse<>(401, "引擎认证失败", null);
        } catch (HttpClientErrorException.NotFound e) {
            return new CommonResponse<>(404, "当前引擎版本不支持状态查询", null);
        } catch (RestClientException e) {
            return new CommonResponse<>(503, "引擎未响应，请检查服务地址和运行状态", null);
        }
    }

    @PostMapping("/{operation:asr|tts|chat}")
    public CommonResponse<Map> debug(@PathVariable("operation") String operation,
                                     @RequestBody Map<String, String> input) {
        CommonResponse<Map> error = checkAccess();
        if (error != null) return error;
        boolean audio = "asr".equals(operation);
        String field = audio ? "audio" : "text";
        String value = input.get(field);
        if (value == null || value.trim().isEmpty() || value.length() > (audio ? 900000 : 500)) {
            return new CommonResponse<>(400, "输入为空或超出长度限制", null);
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, String> payload = new java.util.HashMap<>();
        payload.put(field, value);
        if ("chat".equals(operation) && input.containsKey("draftId")) {
            boolean released = input.containsKey("releaseNo");
            int version;
            try {
                version = Integer.parseInt(input.get(released ? "releaseNo" : "revision"));
            } catch (NumberFormatException e) {
                return new CommonResponse<>(400, "无效版本号", null);
            }
            String sql = released
                    ? "SELECT prompt FROM cc_ai_bot_release WHERE company_id=? AND bot_id=? AND release_no=?"
                    : "SELECT prompt FROM cc_ai_bot_draft WHERE company_id=? AND id=? AND revision=?";
            java.util.List<String> prompts = drafts.queryForList(sql, String.class,
                    adminAccountInfo().getCompanyId(), input.get("draftId"), version);
            if (prompts.size() != 1) return new CommonResponse<>(409, "请重新加载草稿", null);
            payload.put("prompt", prompts.get(0));
        }
        HttpEntity<?> request = new HttpEntity<>(payload, headers);
        try {
            return new CommonResponse<>(client.postForObject(endpoint + "/v1/" + operation, request, Map.class));
        } catch (HttpClientErrorException e) {
            int code = e.getRawStatusCode();
            return new CommonResponse<>(code, code == 429 ? "模型忙，请稍后再试" :
                    code == 401 ? "引擎认证失败" : "请检查输入内容或 WAV 格式", null);
        } catch (RestClientException e) {
            return new CommonResponse<>(503, "引擎或模型不可用，请检查服务状态", null);
        }
    }
}
