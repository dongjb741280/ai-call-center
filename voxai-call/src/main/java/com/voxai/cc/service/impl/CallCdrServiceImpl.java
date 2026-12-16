package com.voxai.cc.service.impl;

import com.alibaba.fastjson.JSON;
import com.voxai.cc.cdr.CdrCompletion;
import com.voxai.cc.cdr.CdrPersistenceService;
import com.voxai.cc.cdr.CdrPublisher;
import com.voxai.core.util.CdrTimes;
import com.voxai.core.entity.*;
import com.voxai.core.mapper.*;
import com.voxai.core.po.*;
import org.apache.commons.lang3.RandomStringUtils;
import org.apache.commons.lang3.StringUtils;
import com.voxai.core.constant.Constant;
import com.voxai.core.enums.Direction;
import com.voxai.core.enums.ErrorCode;
import com.voxai.core.enums.NextType;
import com.voxai.core.mapper.base.BaseMapper;
import com.voxai.core.util.DateTimeUtil;
import com.voxai.core.util.SnowflakeIdWorker;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import com.voxai.cc.cache.CacheService;
import com.voxai.cc.entity.MakeCallVo;
import com.voxai.cc.exception.BusinessException;
import com.voxai.cc.fs.FsListen;
import com.voxai.cc.service.AgentService;
import com.voxai.cc.service.CallCdrService;
import com.voxai.cc.util.RandomUtil;
import com.voxai.cc.websocket.WebSocketHandler;
import com.voxai.cc.websocket.response.WsResponseEntity;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * @author dongjb
 * @date 2026/07/27
 */
@Component
public class CallCdrServiceImpl extends BaseServiceImpl<CallLog> implements CallCdrService {

    @Autowired private CdrPersistenceService cdrPersistence;
    @Autowired private CdrPublisher cdrPublisher;
    @Value("${cdr.notify.version:1}") private int notifyVersion;
    @Value("${crm.cdr.callbackUrl:http://127.0.0.1:48080/admin-api/crm/call/cdr-callback}")
    private String crmCdrCallbackUrl;

    @Autowired
    private CallLogMapper callLogMapper;

    @Autowired
    private CallDetailMapper callDetailMapper;

    @Autowired
    private CallDeviceMapper callDeviceMapper;

    @Autowired
    private PushLogMapper pushLogMapper;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private CacheService cacheService;

    @Autowired
    private WebSocketHandler webSocketHandler;

    @Autowired
    private FsListen fsListen;

    @Autowired
    protected SnowflakeIdWorker snowflakeIdWorker;

    @Autowired
    private AgentService agentService;

    @Autowired
    private com.voxai.cc.service.InnerCallService innerCallService;

    @Value("${call.cdr.pressure:0}")
    private Integer callCdrPressure;

    @Value("${voxai.minio.server}")
    private String ossServer;


    @Override
    BaseMapper<CallLog> baseMapper() {
        return callLogMapper;
    }

    @Override
    public int saveCallDevice(CallDevice device) {
        if (callCdrPressure == 1 && cdrPublisher.publish(Constant.DEVOCE_KEY, device)) { return 1; }
        return cdrPersistence.saveDevice(device);
    }

    @Override
    public int saveCallDetail(List<CallDetail> details) {
        if (CollectionUtils.isEmpty(details)) { return 0; }
        for (CallDetail detail : details) {
            if (callCdrPressure != 1 || !cdrPublisher.publish(Constant.DETAIL_KEY, detail)) {
                cdrPersistence.saveDetails(java.util.Collections.singletonList(detail));
            }
        }
        return details.size();
    }

    @Override
    public int saveOrUpdateCallLog(CallLog log) {
        if (log == null) { return 0; }
        if (callCdrPressure == 1 && cdrPublisher.publish(Constant.CALLLOG_KEY, log)) { return 1; }
        return cdrPersistence.saveLog(log);
    }

    @Override
    public void completeCall(CdrCompletion completion) {
        completion.setNotifyVersion(notifyVersion);
        // Task recovery reads the final CDR as its durable completion fence. Do not leave
        // a gap between clearing its Redis context and committing its final snapshot.
        if (completion.getCallLog().getTaskId() != null || callCdrPressure != 1 || !cdrPublisher.publish(Constant.CALL_COMPLETE_KEY, completion)) {
            cdrPersistence.complete(completion);
        }
    }

    @Override
    public CallLogPo getCall(Long companyId, Long callId) {
        CallLogPo callLogPo = callLogMapper.getCall(companyId, callId, null);
        if (callLogPo == null) {
            try {
                callLogPo = callLogMapper.getCall(companyId, callId, CdrTimes.month(callId));
            } catch (org.springframework.jdbc.BadSqlGrammarException error) {
                if (error.getSQLException().getErrorCode() != 1146) { throw error; }
            }
        }
        if (callLogPo != null) {
            CdrTimes.normalize(callLogPo);
            callLogPo.setOssServer(ossServer);
        }
        return callLogPo;
    }


    @Override
    public int savePushLog(PushLog pushLog) {
        return pushLogMapper.insertSelective(pushLog);
    }

    @Override
    public int makeCall(MakeCallVo makeCallVo, AgentInfo agentInfo) {
        if (makeCallVo.getCallType() == com.voxai.core.enums.CallType.INNER_CALL) {
            innerCallService.makeCall(makeCallVo, agentInfo);
            return 0;
        }
        Long callId = snowflakeIdWorker.nextId();
        String deviceId = RandomStringUtils.randomNumeric(16);
        Long now = Instant.now().toEpochMilli();
        GroupInfo groupInfo = cacheService.getGroupInfo(agentInfo.getGroupId());

        CallInfo callInfo = CallInfo.CallInfoBuilder.builder().withCallId(callId).withAgentKey(agentInfo.getAgentKey()).withAgentName(agentInfo.getAgentName()).withLoginType(agentInfo.getLoginType()).withCompanyId(agentInfo.getCompanyId()).withGroupId(agentInfo.getGroupId()).withCtiHost(agentInfo.getHost())
//                .withCaller(caller)
                .withCalled(makeCallVo.getCalled())
//                .withCallerDisplay(callerDisplay)
//                .withCalledDisplay(calledDisplay)
                .withDirection(Direction.OUTBOUND).withCallType(makeCallVo.getCallType()).withCallTime(now).withGroupId(agentInfo.getGroupId()).withFollowData(makeCallVo.getFollowData()).withUuid1(makeCallVo.getUuid1()).withUuid2(makeCallVo.getUuid2()).build();

        DeviceInfo deviceInfo = DeviceInfo.DeviceInfoBuilder.builder().withDeviceId(deviceId).withCaller("").withCalled("").withCallTime(now).withCallId(callId).withCdrType(2).withDeviceType(1).withAgentKey(agentInfo.getAgentKey()).build();


        callInfo.setHiddenCustomer(agentInfo.getHiddenCustomer());
        callInfo.getDeviceList().add(deviceId);
        callInfo.getNextCommands().add(new NextCommand(deviceId, NextType.NEXT_CALL_OTHER, null));

        switch (makeCallVo.getCallType()) {
            case OUTBOUNT_CALL:
                outboundCall(agentInfo, makeCallVo, groupInfo, callInfo, deviceInfo);
                break;

            case BOTH_CALL:
                bothCall(agentInfo, makeCallVo, groupInfo, callInfo, deviceInfo);
                break;

            default:
                throw new BusinessException(ErrorCode.CALLTYPE_ERROR);
        }
        return 0;
    }

    @Override
    public void hangupCall(CallInfo callInfo, String deviceId) {
        if (callInfo.getCallType() == com.voxai.core.enums.CallType.INNER_CALL && StringUtils.isBlank(deviceId)) {
            callInfo.getDeviceList().forEach(id -> fsListen.hangupCall(callInfo.getMediaHost(), callInfo.getCallId(), id));
            return;
        }
        fsListen.hangupCall(callInfo.getMediaHost(), callInfo.getCallId(), deviceId);
    }

    @Override
    public void hold(CallInfo callInfo, String deviceId) {
        List<String> list = callInfo.getDeviceList();
        list.remove(deviceId);
        fsListen.bridgeBreak(callInfo.getMediaHost(), list.get(0));
        fsListen.holdPlay(callInfo.getMediaHost(), list.get(0), "hold.wav");
    }

    @Override
    public void cancelHold(CallInfo callInfo, String deviceId) {
        fsListen.bridgeCall(callInfo.getMediaHost(), callInfo.getCallId(), callInfo.getDeviceList().get(0), callInfo.getDeviceList().get(1));
    }

    @Override
    public void readyMute(CallInfo callInfo, String deviceId) {
        fsListen.sendBgapiMessage(callInfo.getMediaHost(), "uuid_audio", deviceId + " start read mute 1");
    }

    @Override
    public void cancelMute(CallInfo callInfo, String deviceId) {
        fsListen.sendBgapiMessage(callInfo.getMediaHost(), "uuid_audio", deviceId + " stop");
    }

    @Override
    public List<CallDevice> callDeviceList(Map<String, Object> params) {
        Object month = params.get("monthTime");
        if (month != null && !month.toString().isEmpty()) {
            com.voxai.cc.cdr.CdrMonthTables.validate(month.toString());
        }
        List<CallDevice> devices = callDeviceMapper.selectListByMap(params);
        devices.forEach(CdrTimes::normalize);
        return devices;
    }

    /**
     * @param agentInfo
     * @param makeCallVo
     * @param groupInfo
     * @param callInfo
     * @param deviceInfo
     */
    private void outboundCall(AgentInfo agentInfo, MakeCallVo makeCallVo, GroupInfo groupInfo, CallInfo callInfo, DeviceInfo deviceInfo) {
        if (agentInfo.getLoginType() == null) {
            throw new BusinessException(ErrorCode.PARAMETER_ERROR, "loginType未设置");
        }
        String caller = null, callerDisplay = null, calledDisplay = null;
        switch (agentInfo.getLoginType()) {
            case 1:
            case 2:
                caller = agentInfo.getSips().get(0);
                callerDisplay = agentInfo.getAgentId();
                break;
            case 3:
                //使用手机号码
                caller = agentInfo.getSipPhone();
                if (StringUtils.isNoneBlank(callerDisplay)) {
                    //先从坐席获取，坐席没有则从技能组获取
                    if (StringUtils.isNoneBlank(agentInfo.getDisplay())) {
                        callerDisplay = agentInfo.getDisplay();
                    } else {
                        callerDisplay = RandomUtil.getRandom(groupInfo.getCallerDisplays());
                    }
                }
                break;
            default:
                break;
        }
        calledDisplay = RandomUtil.getRandom(groupInfo.getCalledDisplays());
        if (StringUtils.isBlank(callerDisplay)) {
            throw new BusinessException(ErrorCode.CALLER_DISPLAY_ERROR);
        }
        if (StringUtils.isBlank(calledDisplay)) {
            throw new BusinessException(ErrorCode.CALLED_DISPLAY_ERROR);
        }

        //设置显号
        callInfo.setCallerDisplay(callerDisplay);
        callInfo.setCalledDisplay(calledDisplay);

        //设置推送地址
        CompanyInfo companyInfo = cacheService.getCompany(agentInfo.getCompanyId());
        callInfo.setHiddenCustomer(companyInfo.getHiddenCustomer());
        Map<String, Object> followData = makeCallVo.getFollowData();
        boolean crmCall = followData != null && followData.containsKey("crmBizType");
        callInfo.setCdrNotifyUrl(crmCall ? crmCdrCallbackUrl : companyInfo.getNotifyUrl());

        RouteGetway routeGetway = cacheService.getRouteGetway(callInfo.getCompanyId(), caller);
        if (routeGetway == null) {
            logger.error("agent:{} make call:{} origin route error", agentInfo.getAgentKey(), callInfo.getCallId());
            throw new BusinessException(ErrorCode.CALL_ROUTE_ERROR);
        }
        callInfo.setCaller(caller);
        deviceInfo.setCaller(callerDisplay);
        deviceInfo.setCalled(caller);
        deviceInfo.setDisplay(callerDisplay);
        callInfo.getDeviceInfoMap().put(deviceInfo.getDeviceId(), deviceInfo);
        cacheService.addCallInfo(callInfo);
        cacheService.addDevice(deviceInfo.getDeviceId(), callInfo.getCallId());

        // Persist call ownership before originate or sendMessgae (which also broadcasts to MQ).
        AgentState previousState = agentInfo.getAgentState();
        agentInfo.setBeforeState(agentInfo.getAgentState());
        agentInfo.setBeforeTime(agentInfo.getStateTime());
        agentInfo.setStateTime(Instant.now().getEpochSecond());
        agentInfo.setAgentState(AgentState.OUT_CALL);
        agentInfo.setCallId(callInfo.getCallId());
        agentInfo.setDeviceId(deviceInfo.getDeviceId());
        cacheService.addAgentInfo(agentInfo);

        logger.info("agent:{} makecall, callId:{}, caller:{} called:{}", agentInfo.getAgentKey(), callInfo.getCallId(), callerDisplay, caller);
        try {
            fsListen.makeCall(routeGetway, callerDisplay, caller, callInfo.getCallId(), deviceInfo.getDeviceId(), null, null);
        } catch (RuntimeException failure) {
            agentInfo.setCallId(null);
            agentInfo.setDeviceId(null);
            agentInfo.setAgentState(previousState);
            cacheService.addAgentInfo(agentInfo);
            cacheService.removeCallInfo(callInfo.getCallId());
            throw failure;
        }
        // Re-read after originate: an immediate ESL event may already have advanced the state.
        AgentInfo current = cacheService.getAgentInfo(agentInfo.getAgentKey());
        webSocketHandler.sendMessgae(current == null ? agentInfo : current, JSON.toJSONString(
                new WsResponseEntity<>(AgentState.OUT_CALL.name(), agentInfo.getAgentKey())));
        agentService.saveAgentLog(agentInfo);
    }

    /**
     * 双向外呼
     *
     * @param agentInfo
     * @param makeCallVo
     * @param groupInfo
     * @param callInfo
     * @param deviceId
     */
    private void bothCall(AgentInfo agentInfo, MakeCallVo makeCallVo, GroupInfo groupInfo, CallInfo callInfo, DeviceInfo deviceId) {

    }


}
