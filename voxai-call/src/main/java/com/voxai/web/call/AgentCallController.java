package com.voxai.web.call;

import com.voxai.core.enums.ErrorCode;
import com.voxai.core.po.AgentInfo;
import com.voxai.core.po.AgentState;
import com.voxai.core.po.CallInfo;
import com.voxai.core.po.CommonResponse;
import com.voxai.core.entity.VdnPhone;
import com.voxai.core.entity.RouteGetway;
import com.voxai.core.enums.CallType;
import com.voxai.core.enums.Direction;
import com.voxai.core.enums.NextType;
import com.voxai.core.po.DeviceInfo;
import com.voxai.core.po.NextCommand;
import com.voxai.core.po.CompanyInfo;
import com.voxai.core.util.SnowflakeIdWorker;
import org.apache.commons.lang3.RandomStringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import com.voxai.cc.entity.MakeCallVo;
import com.voxai.cc.exception.BusinessException;
import com.voxai.web.base.BaseController;

/**
 * @author dongjb
 * @date 2026/07/27
 */
@RestController
@RequestMapping("/cti/call")
public class AgentCallController extends BaseController {
    private Logger logger = LoggerFactory.getLogger(AgentCallController.class);

    @Autowired
    private SnowflakeIdWorker snowflakeIdWorker;

    @Autowired
    private com.voxai.cc.service.AgentService agentService;


    /**
     * RestTemplate restTemplate = new RestTemplate();
     * <p>
     * restTemplate.getInterceptors().add(new BasicAuthenticationInterceptor("user", "pwd"));
     *
     * @return
     */
    @ModelAttribute("agentInfo")
    public AgentInfo agentInfo() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null) {
            return null;
        }
        return (AgentInfo) authentication.getPrincipal();
    }

    /**
     * 5.2.1 发起呼叫
     *
     * @param agentInfo
     * @return
     */
    @PostMapping("makeCall")
    public CommonResponse makeCall(@ModelAttribute("agentInfo") AgentInfo agentInfo, @RequestBody @Validated MakeCallVo makeCallVo) {
        // 从缓存获取实时坐席状态，认证主体可能残留上次通话的callId
        AgentInfo cached = cacheService.getAgentInfo(agentInfo.getAgentKey());
        if (cached != null && cached.getAgentState() != null) {
            if (cached.getCallId() != null || cached.getAgentState() == AgentState.TALKING) {
                return new CommonResponse(ErrorCode.AGENT_CALLING);
            }
        }
        if (makeCallVo.getCallType() == null) {
            return new CommonResponse(ErrorCode.CALLTYPE_ERROR);
        }
        VdnPhone vdnPhone = cacheService.getVdnPhone(makeCallVo.getCalled());
        boolean agentExtension = isAgentExtension(makeCallVo.getCalled(), agentInfo.getCompanyId());
        if (makeCallVo.getCallType() == CallType.OUTBOUNT_CALL && !agentExtension && vdnPhone != null
                && agentInfo.getCompanyId() != null && agentInfo.getCompanyId().equals(vdnPhone.getCompanyId())) {
            callVdn(agentInfo, vdnPhone);
            logger.info("agent:{} make VDN call:{}", agentInfo.getAgentKey(), vdnPhone.getPhone());
            return new CommonResponse();
        }
        callCdrService.makeCall(makeCallVo, agentInfo);
        logger.info("agent:{} makecall:{}", agentInfo.getAgentKey(), makeCallVo.toString());
        return new CommonResponse();
    }

    private boolean isAgentExtension(String called, Long companyId) {
        if (StringUtils.isBlank(called) || companyId == null) return false;
        com.voxai.core.entity.Agent agent = agentService.getAgentBySip(called);
        return agent != null && companyId.equals(agent.getCompanyId());
    }

    private void callVdn(AgentInfo agent, VdnPhone vdnPhone) {
        if (agent == null || StringUtils.isBlank(agent.getCalled()) || agent.getCompanyId() == null
                || vdnPhone == null || StringUtils.isBlank(vdnPhone.getPhone())) {
            throw new BusinessException(ErrorCode.CALL_NUMBER_ERROR);
        }
        RouteGetway route = cacheService.getRouteGetway(agent.getCompanyId(), agent.getCalled());
        if (route == null) throw new BusinessException(ErrorCode.CALL_ROUTE_ERROR);
        String media = fsListen.availableMedia();
        if (StringUtils.isBlank(media)) throw new BusinessException(ErrorCode.MEDIA_NOT_AVALIABLE);
        CompanyInfo company = cacheService.getCompany(agent.getCompanyId());
        if (company == null) throw new BusinessException(ErrorCode.COMPANY_NOT_AVALIABLE);

        Long callId = snowflakeIdWorker.nextId();
        String deviceId = RandomStringUtils.randomNumeric(16);
        long now = System.currentTimeMillis();
        CallInfo call = CallInfo.CallInfoBuilder.builder().withCallId(callId)
                .withAgentKey(agent.getAgentKey()).withAgentName(agent.getAgentName())
                .withLoginType(agent.getLoginType()).withCompanyId(agent.getCompanyId())
                .withGroupId(agent.getGroupId()).withCtiHost(agent.getHost())
                .withCaller(vdnPhone.getPhone()).withCalled(vdnPhone.getPhone())
                .withCallerDisplay(vdnPhone.getPhone()).withCalledDisplay(vdnPhone.getPhone())
                .withDirection(Direction.OUTBOUND).withCallType(CallType.OUTBOUNT_CALL)
                .withCallTime(now).build();
        call.setMediaHost(media);
        call.setCdrNotifyUrl(company.getNotifyUrl());
        DeviceInfo device = DeviceInfo.DeviceInfoBuilder.builder().withDeviceId(deviceId)
                .withCaller(vdnPhone.getPhone()).withCalled(agent.getCalled())
                .withDisplay(vdnPhone.getPhone()).withCallTime(now).withCallId(callId)
                .withCdrType(2).withDeviceType(1).withAgentKey(agent.getAgentKey()).build();
        call.getDeviceList().add(deviceId);
        call.getDeviceInfoMap().put(deviceId, device);
        call.getNextCommands().add(new NextCommand(deviceId, NextType.NEXT_VDN, null));
        call.setCalledAgentKey(null);
        AgentState previousState = agent.getAgentState();
        if (!cacheService.tryClaimAgentCall(agent.getAgentKey(), callId)) {
            throw new BusinessException(ErrorCode.AGENT_CALLING);
        }
        try {
            cacheService.addCallInfo(call);
            cacheService.addDevice(deviceId, callId);
            agent.setCallId(callId);
            agent.setDeviceId(deviceId);
            agent.setBeforeState(previousState);
            agent.setBeforeTime(agent.getStateTime());
            agent.setAgentState(AgentState.OUT_CALL);
            agent.setStateTime(now / 1000);
            cacheService.addAgentInfo(agent);
            // First ring the logged-in agent endpoint. The VDN is entered from NEXT_VDN
            // after answer, so FreeSWITCH must not resolve the VDN as a local SIP user.
            fsListen.makeCall(media, route, vdnPhone.getPhone(), agent.getCalled(), callId, deviceId, null, null);
        } catch (RuntimeException failure) {
            agent.setCallId(null);
            agent.setDeviceId(null);
            agent.setAgentState(previousState);
            agent.setStateTime(now / 1000);
            cacheService.addAgentInfo(agent);
            cacheService.removeCallInfo(callId);
            cacheService.releaseAgentCall(agent.getAgentKey(), callId);
            throw failure;
        }
    }

    /**
     * 5.2.2 挂断
     *
     * @param agentInfo
     * @return
     */
    @PostMapping("hangup")
    public CommonResponse hangup(@ModelAttribute("agentInfo") AgentInfo agentInfo) {
        // 从缓存获取实时callId，认证主体可能已过期
        AgentInfo cached = cacheService.getAgentInfo(agentInfo.getAgentKey());
        Long callId = cached != null ? cached.getCallId() : agentInfo.getCallId();
        if (callId == null) {
            throw new BusinessException(ErrorCode.CALL_NOT_EXIST);
        }
        CallInfo callInfo = cacheService.getCallInfo(callId);
        String deviceId = cached != null ? cached.getDeviceId() : agentInfo.getDeviceId();
        if (callInfo == null || deviceId == null) {
            throw new BusinessException(ErrorCode.CALL_NOT_EXIST);
        }
        callCdrService.hangupCall(callInfo, deviceId);
        logger.info("agent:{} hangupCall callId:{} deviceId:{}", agentInfo.getAgentKey(), callId, deviceId);
        agentInfo.setCallId(null);
        agentInfo.setDeviceId(null);
        return new CommonResponse();
    }


    /**
     * 5.2.3 保持
     * 坐席听不到用户声音，用户听到的是保持音
     *
     * @param agentInfo
     * @return
     */
    @PostMapping("hold")
    public CommonResponse hold(@ModelAttribute("agentInfo") AgentInfo agentInfo) {
        AgentInfo cached = cacheService.getAgentInfo(agentInfo.getAgentKey());
        Long callId = cached != null ? cached.getCallId() : agentInfo.getCallId();
        CallInfo callInfo = cacheService.getCallInfo(callId);
        if (callId == null || callInfo == null) {
            throw new BusinessException(ErrorCode.CALL_NOT_EXIST);
        }
        callCdrService.hold(callInfo, cached != null ? cached.getDeviceId() : agentInfo.getDeviceId());
        return new CommonResponse();
    }

    /**
     * 5.2.4 取消保持
     *
     * @param agentInfo
     * @return
     */
    @PostMapping("cancelHold")
    public CommonResponse cancelHold(@ModelAttribute("agentInfo") AgentInfo agentInfo) {
        AgentInfo cached = cacheService.getAgentInfo(agentInfo.getAgentKey());
        Long callId = cached != null ? cached.getCallId() : agentInfo.getCallId();
        CallInfo callInfo = cacheService.getCallInfo(callId);
        if (callId == null || callInfo == null) {
            throw new BusinessException(ErrorCode.CALL_NOT_EXIST);
        }
        callCdrService.cancelHold(callInfo, cached != null ? cached.getDeviceId() : agentInfo.getDeviceId());
        return new CommonResponse();
    }


    /**
     * 5.2.10 静音
     * 坐席可以听到用户声音，用户听不到坐席声音
     *
     * @param agentInfo
     * @return
     */
    @PostMapping("readyMute")
    public CommonResponse readyMute(@ModelAttribute("agentInfo") AgentInfo agentInfo) {
        AgentInfo cached = cacheService.getAgentInfo(agentInfo.getAgentKey());
        Long callId = cached != null ? cached.getCallId() : agentInfo.getCallId();
        CallInfo callInfo = cacheService.getCallInfo(callId);
        if (callId == null || callInfo == null) {
            throw new BusinessException(ErrorCode.CALL_NOT_EXIST);
        }
        callCdrService.readyMute(callInfo, cached != null ? cached.getDeviceId() : agentInfo.getDeviceId());
        return new CommonResponse();
    }

    /**
     * 5.2.11 取消静音
     *
     * @param agentInfo
     * @return
     */
    @PostMapping("cancelMute")
    public CommonResponse cancelMute(@ModelAttribute("agentInfo") AgentInfo agentInfo) {
        AgentInfo cached = cacheService.getAgentInfo(agentInfo.getAgentKey());
        Long callId = cached != null ? cached.getCallId() : agentInfo.getCallId();
        CallInfo callInfo = cacheService.getCallInfo(callId);
        if (callId == null || callInfo == null) {
            throw new BusinessException(ErrorCode.CALL_NOT_EXIST);
        }
        callCdrService.cancelMute(callInfo, cached != null ? cached.getDeviceId() : agentInfo.getDeviceId());
        return new CommonResponse();
    }
}
