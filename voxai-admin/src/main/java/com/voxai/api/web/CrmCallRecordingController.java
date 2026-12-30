package com.voxai.api.web;

import com.voxai.api.exception.BusinessException;
import com.voxai.core.enums.ErrorCode;
import com.voxai.core.mapper.CallLogMapper;
import com.voxai.core.po.CallLogPo;
import com.voxai.core.po.CommonResponse;
import com.voxai.core.util.CdrTimes;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import io.minio.http.Method;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Internal CRM recording URL endpoint, authenticated by the shared callback secret. */
@RestController
@RequestMapping("config/crmCallRecording")
public class CrmCallRecordingController {
    private static final String RECORD_PREFIX = "/cc-record/";

    @Autowired private CallLogMapper callLogMapper;
    @Autowired(required = false) private MinioClient minioClient;
    @Value("${cdr.notify.callbackSecret:}") private String callbackSecret;

    @GetMapping("/{callId}")
    public CommonResponse<String> recordingUrl(
            @RequestHeader(value = "X-CRM-Callback-Secret", required = false) String secret,
            @PathVariable Long callId) {
        if (!validSecret(secret) || callId == null || callId <= 0 || minioClient == null) {
            throw unavailable();
        }
        CallLogPo call = callLogMapper.getCall(null, callId, CdrTimes.month(callId));
        if (call == null || StringUtils.isEmpty(call.getRecord()) || !call.getRecord().startsWith(RECORD_PREFIX)) {
            throw unavailable();
        }
        String object = call.getRecord().substring(RECORD_PREFIX.length());
        if (object.isEmpty()) throw unavailable();
        try {
            minioClient.statObject(StatObjectArgs.builder().bucket("cc-record").object(object).build());
            String url = minioClient.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                    .method(Method.GET).bucket("cc-record").object(object).expiry(300).build());
            return new CommonResponse<>(url);
        } catch (Exception error) {
            throw unavailable();
        }
    }

    @GetMapping(value = "/download/{callId}", produces = "audio/wav")
    public ResponseEntity<byte[]> recordingBytes(
            @RequestHeader(value = "X-CRM-Callback-Secret", required = false) String secret,
            @PathVariable Long callId) {
        if (!validSecret(secret) || callId == null || callId <= 0 || minioClient == null) throw unavailable();
        CallLogPo call = callLogMapper.getCall(null, callId, CdrTimes.month(callId));
        if (call == null || StringUtils.isEmpty(call.getRecord()) || !call.getRecord().startsWith(RECORD_PREFIX)) throw unavailable();
        String object = call.getRecord().substring(RECORD_PREFIX.length());
        if (object.isEmpty()) throw unavailable();
        try (java.io.InputStream stream = minioClient.getObject(GetObjectArgs.builder().bucket("cc-record").object(object).build())) {
            return ResponseEntity.ok().contentType(MediaType.parseMediaType("audio/wav")).body(org.apache.commons.io.IOUtils.toByteArray(stream));
        } catch (Exception error) {
            throw unavailable();
        }
    }

    private boolean validSecret(String supplied) {
        return StringUtils.hasText(callbackSecret) && StringUtils.hasText(supplied)
                && MessageDigest.isEqual(callbackSecret.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8));
    }

    private BusinessException unavailable() {
        return new BusinessException(ErrorCode.FILE_NOT_EXIST, "录音文件暂不可用");
    }
}
