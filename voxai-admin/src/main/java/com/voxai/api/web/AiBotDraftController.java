package com.voxai.api.web;

import com.voxai.core.po.CommonResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("admin/engine/drafts")
public class AiBotDraftController extends BaseController {
    private final JdbcTemplate db;

    public AiBotDraftController(JdbcTemplate db) {
        this.db = db;
    }

    public static class Draft {
        public String id;
        public String name;
        public String prompt;
        public String greeting;
        public int revision;
    }

    @GetMapping
    public CommonResponse<List<Draft>> list() {
        Long company = adminAccountInfo().getCompanyId();
        if (!Long.valueOf(1L).equals(company)) return new CommonResponse<>(403, "仅平台管理员可管理草稿", null);
        return new CommonResponse<>(db.query(
                "SELECT id,name,prompt,greeting,revision FROM cc_ai_bot_draft WHERE company_id=? ORDER BY name",
                (rs, row) -> {
                    Draft d = new Draft();
                    d.id = rs.getString("id");
                    d.name = rs.getString("name");
                    d.prompt = rs.getString("prompt");
                    d.greeting = rs.getString("greeting");
                    d.revision = rs.getInt("revision");
                    return d;
                }, company));
    }

    private boolean valid(String value, int max) {
        return value != null && !value.trim().isEmpty() && value.length() <= max;
    }

    @PostMapping
    public CommonResponse<Draft> save(@RequestBody Draft d) {
        Long company = adminAccountInfo().getCompanyId();
        if (!Long.valueOf(1L).equals(company)) return new CommonResponse<>(403, "仅平台管理员可管理草稿", null);
        if (!valid(d.name, 80) || !valid(d.prompt, 2000) || !valid(d.greeting, 300)) {
            return new CommonResponse<>(400, "请检查名称、提示词和开场白", null);
        }
        d.name = d.name.trim();
        try {
            if (d.id == null) {
                d.id = UUID.randomUUID().toString();
                d.revision = 1;
                db.update("INSERT INTO cc_ai_bot_draft (id,company_id,name,prompt,greeting,revision) VALUES (?,?,?,?,?,?)",
                        d.id, company, d.name, d.prompt, d.greeting, d.revision);
            } else {
                int changed = db.update("UPDATE cc_ai_bot_draft SET name=?,prompt=?,greeting=?,revision=revision+1 " +
                        "WHERE company_id=? AND id=? AND revision=?", d.name, d.prompt, d.greeting, company, d.id, d.revision);
                if (changed != 1) return new CommonResponse<>(409, "草稿已变化，请重新打开后再编辑", null);
                d.revision++;
            }
            return new CommonResponse<>(d);
        } catch (DuplicateKeyException e) {
            return new CommonResponse<>(409, "机器人名称已存在", null);
        }
    }
}
