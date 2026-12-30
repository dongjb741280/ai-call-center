package com.voxai.cc.websocket.handler;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.voxai.core.po.*;
import org.apache.commons.lang3.StringUtils;
import com.voxai.core.entity.RouteGetway;
import com.voxai.core.mapper.TaskManagementMapper;
import com.voxai.core.entity.TaskConfig;
import com.voxai.core.enums.CallType;
import com.voxai.core.enums.Direction;
import com.voxai.core.enums.ErrorCode;
import com.voxai.core.enums.NextType;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import com.voxai.cc.configration.HandlerType;
import com.voxai.cc.util.RandomUtil;
import com.voxai.cc.websocket.handler.base.WsBaseHandler;
import com.voxai.cc.websocket.response.WsCallEntity;
import com.voxai.cc.websocket.response.WsResponseEntity;
import com.voxai.cc.websocket.event.WsMakeCallEvent;

import java.time.Instant;

/**
 * @author dongjb
 * @date 2026/07/27
 */
@Component
@HandlerType("WS_MAKE_CALL")
public class WsMakeCallHandler extends WsBaseHandler<WsMakeCallEvent> {

    @org.springframework.beans.factory.annotation.Autowired
    private TaskManagementMapper taskManagementMapper;

    @org.springframework.beans.factory.annotation.Autowired
    private com.voxai.cc.service.InnerCallService innerCallService;

    @Value("${crm.cdr.callbackUrl:http://127.0.0.1:48080/admin-api/crm/call/cdr-callback}")
    private String crmCdrCallbackUrl;

    @Override
    public void handleEvent(WsMakeCallEvent event) {
        if (StringUtils.isBlank(event.getCalled())) {
            sendMessage(event, new WsResponseEntity<>(ErrorCode.CALL_NUMBER_ERROR, AgentState.OUT_CALL.name(), event.getAgentKey()));
            return;
        }
        /**
         * 呼叫类型没有匹配上
         */
        if (event.getCallType() == null) {
            logger.warn("agent:{} callType error", event.getAgentKey());
            sendMessage(event, new WsResponseEntity<>(ErrorCode.CALLTYPE_ERROR, AgentState.OUT_CALL.name(), event.getAgentKey()));
            event.getChannel().close();
            return;
        }
        if (event.getFollowData() != null) {
            if (JSONObject.toJSONString(event.getFollowData()).length() > 2048) {
                sendMessage(event, new WsResponseEntity<>(ErrorCode.CALLTYPE_ERROR, AgentState.OUT_CALL.name(), event.getAgentKey()));
                return;
            }
        }
        AgentInfo agentInfo = getAgent(event);
        if (event.getCallType() == CallType.INNER_CALL) {
            com.voxai.cc.entity.MakeCallVo request = new com.voxai.cc.entity.MakeCallVo();
            request.setCallType(CallType.INNER_CALL); request.setCalled(event.getCalled());
            request.setFollowData(event.getFollowData()); request.setUuid1(event.getUuid1()); request.setUuid2(event.getUuid2());
            try {
                if (event.getTaskId() != null) throw new com.voxai.cc.exception.BusinessException(ErrorCode.PARAMETER_ERROR);
                innerCallService.makeCall(request, agentInfo);
            } catch (com.voxai.cc.exception.BusinessException error) {
                sendMessage(event, new WsResponseEntity<>(error.getErrorCode(), error.getMessage(), AgentState.INNER_CALL.name(), event.getAgentKey()));
            }
            return;
        }
        if (event.getTaskId() != null) {
            TaskConfig task = taskManagementMapper.selectTaskForCall(agentInfo.getCompanyId(), event.getTaskId());
            if (task == null) {
                sendMessage(event, new WsResponseEntity<>(ErrorCode.PARAMETER_ERROR, AgentState.OUT_CALL.name(), event.getAgentKey()));
                return;
            }
        }
        if (agentInfo.getAgentState().name().contains("CALL") || agentInfo.getAgentState() == AgentState.TALKING) {
            sendMessage(event, new WsResponseEntity<>(ErrorCode.AGENT_CALLING, event.getCmd(), event.getAgentKey()));
            return;
        }

        /**
         * 1 sip
         * 2 webrtc
         * 3 phone
         */
        Integer loginType = agentInfo.getLoginType();
        String caller = null;
        String callerDisplay = null;
        String calledDisplay = null;
        switch (loginType) {
            case 1:
            case 2:
                caller = agentInfo.getSips().get(0);
                break;
            case 3:
                caller = agentInfo.getSipPhone();
                break;
            default:
                break;
        }
        callerDisplay = agentInfo.getAgentId();

        /**
         * 坐席所在的主技能组
         */
        GroupInfo groupInfo = getGroup(agentInfo.getGroupId());
        if (groupInfo == null || groupInfo.getStatus() == 0) {
            sendMessage(event, new WsResponseEntity<>(ErrorCode.AGENT_GROUP_NULL, AgentState.OUT_CALL.name(), event.getAgentKey()));
            return;
        }

        /**
         * 被叫显号
         */
        calledDisplay = getCalledDisplay(event, groupInfo, agentInfo);

        Long callId = snowflakeIdWorker.nextId();
        Long now = Instant.now().toEpochMilli();
        CallInfo callInfo = CallInfo.CallInfoBuilder.builder().withCallId(callId).withAgentKey(agentInfo.getAgentKey()).withAgentName(agentInfo.getAgentName()).withLoginType(agentInfo.getLoginType()).withCompanyId(agentInfo.getCompanyId()).withGroupId(agentInfo.getGroupId()).withCaller(caller).withCalled(event.getCalled()).withCallerDisplay(callerDisplay).withCalledDisplay(calledDisplay).withDirection(Direction.OUTBOUND).withCallType(event.getCallType()).withCallTime(now).withCtiHost(agentInfo.getHost()).withFollowData(event.getFollowData()).build();
        callInfo.setTaskId(event.getTaskId());

        switch (event.getCallType()) {
            case OUTBOUNT_CALL:
                //外呼
                outboundCall(agentInfo, callInfo, callerDisplay, caller, event);
                break;
            default:
                break;
        }
    }


    /**
     * 获取被叫显号
     *
     * @param groupInfo
     * @param agentInfo
     * @return
     */
    private String getCalledDisplay(WsMakeCallEvent event, GroupInfo groupInfo, AgentInfo agentInfo) {
        String calledDisplay = null;
        /**
         * sdk传过来优先使用sdk的显号
         */
        if (StringUtils.isNoneBlank(event.getDisplay())) {
            return event.getDisplay();
        }
        if (!StringUtils.isBlank(agentInfo.getDisplay())) {
            return agentInfo.getDisplay();
        }
        return RandomUtil.getRandom(groupInfo.getCalledDisplays());
    }

    /**
     * 坐席外呼
     *
     * @param agentInfo
     * @param callInfo
     * @param callerDisplay
     * @param caller
     * @param event
     */
    private void outboundCall(AgentInfo agentInfo, CallInfo callInfo, String callerDisplay, String caller, WsMakeCallEvent event) {
        String deviceId = getDeviceId();
        callInfo.setCallType(CallType.OUTBOUNT_CALL);
        DeviceInfo deviceInfo = new DeviceInfo();
        deviceInfo.setCaller(agentInfo.getAgentId());
        deviceInfo.setDisplay(callerDisplay);
        deviceInfo.setCalled(caller);
        deviceInfo.setCallTime(callInfo.getCallTime());
        deviceInfo.setCallId(callInfo.getCallId());
        deviceInfo.setDeviceId(deviceId);
        deviceInfo.setCdrType(2);
        deviceInfo.setDeviceType(1);
        deviceInfo.setAgentKey(agentInfo.getAgentKey());
        deviceInfo.setAgentName(agentInfo.getAgentName());

        if (StringUtils.isNoneBlank(event.getUuid1())) {
            callInfo.setUuid1(event.getUuid1());
        }
        if (StringUtils.isNoneBlank(event.getUuid2())) {
            callInfo.setUuid2(event.getUuid2());
        }
        callInfo.getDeviceList().add(deviceId);
        callInfo.getDeviceInfoMap().put(deviceId, deviceInfo);
        callInfo.setHiddenCustomer(agentInfo.getHiddenCustomer());
        callInfo.setAgentName(agentInfo.getAgentName());

        //被叫号码归属地
        callInfo.setNumberLocation("");

        //话单推送地址
        CompanyInfo companyInfo = cacheService.getCompany(agentInfo.getCompanyId());
        callInfo.setHiddenCustomer(companyInfo.getHiddenCustomer());
        // CRM-originated calls identify their business record in followData.
        boolean crmCall = event.getFollowData() != null
                && event.getFollowData().containsKey("crmBizType");
        callInfo.setCdrNotifyUrl(crmCall ? crmCdrCallbackUrl : companyInfo.getNotifyUrl());

        callInfo.getNextCommands().add(new NextCommand(deviceId, NextType.NEXT_CALL_OTHER, null));
        cacheService.addCallInfo(callInfo);
        cacheService.addDevice(deviceId, callInfo.getCallId());

        RouteGetway routeGetway = cacheService.getRouteGetway(callInfo.getCompanyId(), caller);
        if (routeGetway == null) {
            logger.error("agent:{} make call:{} origin route error", agentInfo.getAgentKey(), callInfo.getCallId());
            agentInfo.setBeforeTime(agentInfo.getStateTime());
            agentInfo.setBeforeState(agentInfo.getAgentState());
            agentInfo.setStateTime(Instant.now().getEpochSecond());
            agentInfo.setAgentState(AgentState.AFTER);
            syncAgentStateMessage(agentInfo);
            agentInfo.setCallId(null);

            /**
             * 通知ws坐席请求外呼
             */
            sendMessage(event, new WsResponseEntity<>(ErrorCode.CALL_ROUTE_ERROR, AgentState.OUT_CALL.name(), event.getAgentKey()));
            return;
        }
        logger.info("agent:{} makecall, callId:{}, caller:{} called:{}", event.getAgentKey(), callInfo.getCallId(), callInfo.getCaller(), hiddenNumber(callInfo.getCalled()));
        fsListen.makeCall(event.getMedia(), routeGetway, callerDisplay, caller, callInfo.getCallId(), deviceId, null, null);

        /**
         * 通知ws坐席请求外呼
         */
        WsCallEntity entity = new WsCallEntity();
        entity.setCallId(callInfo.getCallId());
        if (callInfo.getHiddenCustomer() == 1) {
            entity.setCalled(hiddenNumber(callInfo.getCalled()));
        } else {
            entity.setCalled(callInfo.getCalled());
        }
        entity.setCallType(CallType.OUTBOUNT_CALL);
        entity.setGroupId(callInfo.getGroupId());
        sendMessage(event, new WsResponseEntity<>(AgentState.OUT_CALL.name(), event.getAgentKey(), JSON.toJSONString(entity)));

        /**
         * 坐席请求外呼中
         */
        agentInfo.setBeforeState(agentInfo.getAgentState());
        agentInfo.setBeforeTime(agentInfo.getStateTime());
        agentInfo.setStateTime(Instant.now().getEpochSecond());
        agentInfo.setAgentState(AgentState.OUT_CALL);
        agentInfo.setCallId(callInfo.getCallId());
        agentInfo.setDeviceId(deviceId);
        cacheService.addAgentInfo(agentInfo);
        /**
         * 广播坐席状态
         */
        syncAgentStateMessage(agentInfo);
    }
}
