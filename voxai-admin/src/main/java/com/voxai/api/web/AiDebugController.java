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
    private final String endpoint;
    private final String token;

    public AiDebugController(@Value("${intellicall.url:http://127.0.0.1:8088}") String endpoint,
                             @Value("${intellicall.token:}") String token) {
        this.endpoint = endpoint;
        this.token = token;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(180000);
        client = new RestTemplate(factory);
    }

    @PostMapping("/{operation:asr|tts|chat}")
    public CommonResponse<Map> debug(@PathVariable("operation") String operation,
                                     @RequestBody Map<String, String> input) {
        if (!Long.valueOf(1L).equals(adminAccountInfo().getCompanyId())) {
            return new CommonResponse<>(403, "仅平台管理员可调试", null);
        }
        if (token.trim().isEmpty()) {
            return new CommonResponse<>(503, "未配置 IntelliCall-Pro 服务令牌", null);
        }
        boolean audio = "asr".equals(operation);
        String field = audio ? "audio" : "text";
        String value = input.get(field);
        if (value == null || value.trim().isEmpty() || value.length() > (audio ? 900000 : 500)) {
            return new CommonResponse<>(400, "输入为空或超出长度限制", null);
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<?> request = new HttpEntity<>(Collections.singletonMap(field, value), headers);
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
