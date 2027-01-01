package com.voxai.api.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.voxai.core.entity.*;
import com.voxai.core.mapper.*;
import com.voxai.core.po.CommonResponse;
import com.voxai.core.po.AdminAccountInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("config/inboundFlow")
public class InboundFlowController extends BaseController {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private VdnCodeMapper vdnCodes;
    @Autowired private VdnConfigMapper routes;
    @Autowired private VdnPhoneMapper phones;
    @Autowired private IvrWorkflowMapper workflows;

    @PostMapping
    @Transactional(rollbackFor = Exception.class)
    public CommonResponse<String> publish(@ModelAttribute("adminAccountInfo") AdminAccountInfo account, @RequestBody Flow flow) {
        Long company = account.getBindCompanyId();
        if (flow.phone == null || !flow.phone.matches("[0-9]{1,20}") || flow.name == null
                || flow.name.trim().isEmpty() || flow.name.length() > 100 || flow.scheduleId == null
                || flow.fallbackGroup == null || (flow.menu && (flow.branches == null
                || flow.branches.isEmpty() || flow.branches.size() > 10 || flow.audio == null))) {
            return invalid("请填写流程名称、接入号码、日程及转接目标");
        }
        if (!exists("SELECT COUNT(*) FROM cc_vdn_schedule WHERE company_id=? AND id=? AND status=1", company, flow.scheduleId)
                || !groupExists(company, flow.fallbackGroup.toString())) {
            return invalid("请选择本企业可用的日程和技能组");
        }
        if (flow.menu) {
            if (!exists("SELECT COUNT(*) FROM cc_playback WHERE company_id=? AND playback=?", company, flow.audio)) {
                return invalid("请选择本企业的 IVR 提示音");
            }
            Set<String> digits = new HashSet<>();
            for (Branch branch : flow.branches) {
                if (branch == null || branch.key == null || !branch.key.matches("[0-9]")
                        || !digits.add(branch.key) || !validTarget(company, branch)) {
                    return invalid("请为每个不同的按键选择有效的转接目标");
                }
            }
        } else if (!validTarget(company, flow.direct)) {
            return invalid("请选择有效的接听目标");
        }

        // Serialize number changes from this page for the same enterprise.
        jdbc.queryForList("SELECT id FROM cc_company WHERE id=? FOR UPDATE", company);
        List<Long> bindings = jdbc.queryForList(
                "SELECT id FROM cc_vdn_phone WHERE company_id=? AND phone=? FOR UPDATE", Long.class, company, flow.phone);
        if (exists("SELECT COUNT(*) FROM cc_vdn_phone WHERE phone=? AND company_id<>?", flow.phone, company)) {
            return invalid("该号码已被使用");
        }
        if (bindings.size() > 1 || (!bindings.isEmpty() && !bindings.get(0).equals(flow.replacePhoneId))
                || (bindings.isEmpty() && flow.replacePhoneId != null)) {
            return invalid("号码绑定已存在或已变化，请核对后重新选择");
        }

        long now = Instant.now().getEpochSecond();
        Long entry = createVdn(company, flow.name, now);
        if (flow.menu) {
            ObjectNode definition = json.createObjectNode().put("startNode", "menu");
            ArrayNode nodes = definition.putArray("nodes");
            ObjectNode menu = nodes.addObject().put("id", "menu").put("type", "input")
                    .put("file", flow.audio).put("maxDigits", 1).put("timeout", 5).put("defaultNext", "fallback");
            ArrayNode branches = menu.putArray("branches");
            nodes.addObject().put("id", "fallback").put("type", "transfer").put("targetType", "group")
                    .put("targetValue", flow.fallbackGroup.toString());
            for (Branch branch : flow.branches) {
                String nodeId = "key-" + branch.key;
                branches.addObject().put("key", branch.key).put("next", nodeId);
                ObjectNode node = nodes.addObject().put("id", nodeId).put("type", "transfer");
                if ("bot".equals(branch.kind)) {
                    Long botVdn = createVdn(company, flow.name + " · 按 " + branch.key, now);
                    createRoute(company, botVdn, flow, 6, branch.target, now);
                    node.put("targetType", "vdn").put("targetValue", botVdn.toString());
                } else {
                    node.put("targetType", "group").put("targetValue", branch.target);
                }
            }
            IvrWorkflow ivr = new IvrWorkflow();
            ivr.setCompanyId(company);
            ivr.setCts(now);
            ivr.setName(flow.name);
            ivr.setStatus(5);
            ivr.setType(1);
            ivr.setContent(definition.toString());
            workflows.insertSelective(ivr);
            createRoute(company, entry, flow, 3, ivr.getId().toString(), now);
        } else {
            createRoute(company, entry, flow, "bot".equals(flow.direct.kind) ? 6 : 1, flow.direct.target, now);
        }

        VdnPhone phone = new VdnPhone();
        phone.setVdnId(entry);
        if (bindings.isEmpty()) {
            phone.setCompanyId(company);
            phone.setPhone(flow.phone);
            phone.setCts(now);
            phone.setStatus(1);
            phones.insertSelective(phone);
        } else {
            phone.setId(bindings.get(0));
            phone.setUts(now);
            phone.setStatus(1);
            phones.updateByPrimaryKeySelective(phone);
        }
        return new CommonResponse<>(entry.toString());
    }

    private Long createVdn(Long company, String name, long now) {
        VdnCode code = new VdnCode();
        code.setCompanyId(company);
        code.setName(name);
        code.setStatus(1);
        code.setCts(now);
        vdnCodes.insertSelective(code);
        return code.getId();
    }

    private void createRoute(Long company, Long vdn, Flow flow, int type, String target, long now) {
        VdnConfig route = new VdnConfig();
        route.setCompanyId(company);
        route.setVdnId(vdn);
        route.setName(flow.name);
        route.setScheduleId(flow.scheduleId);
        route.setRouteType(type);
        route.setRouteValue(target);
        if (type == 6) route.setPlayValue(flow.fallbackGroup);
        route.setStatus(1);
        route.setCts(now);
        routes.insertSelective(route);
    }

    private boolean validTarget(Long company, Branch branch) {
        if (branch == null || branch.target == null) return false;
        if ("group".equals(branch.kind)) return groupExists(company, branch.target);
        if (!"bot".equals(branch.kind) || !branch.target.matches("[0-9a-fA-F-]{36}@[1-9][0-9]{0,8}")) return false;
        String[] reference = branch.target.split("@");
        return exists("SELECT COUNT(*) FROM cc_ai_bot_release WHERE company_id=? AND bot_id=? AND release_no=?",
                company, reference[0], Integer.valueOf(reference[1]));
    }

    private boolean groupExists(Long company, String group) {
        return group.matches("[1-9][0-9]{0,17}") &&
                exists("SELECT COUNT(*) FROM cc_group WHERE company_id=? AND id=?", company, Long.valueOf(group));
    }

    private boolean exists(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args) > 0;
    }

    private CommonResponse<String> invalid(String message) {
        return new CommonResponse<>(400, message, null);
    }

    public static class Flow {
        public String name;
        public String phone;
        public Long replacePhoneId;
        public Long scheduleId;
        public Long fallbackGroup;
        public boolean menu;
        public String audio;
        public Branch direct;
        public List<Branch> branches;
    }

    public static class Branch {
        public String key;
        public String kind;
        public String target;
    }
}
