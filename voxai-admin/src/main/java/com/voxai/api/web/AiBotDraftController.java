package com.voxai.api.web;

import com.voxai.core.po.CommonResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Map;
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
        public int releaseNo;
    }

    @GetMapping
    public CommonResponse<List<Draft>> list() {
        Long company = adminAccountInfo().getCompanyId();
        if (!Long.valueOf(1L).equals(company)) return new CommonResponse<>(403, "仅平台管理员可管理草稿", null);
        return new CommonResponse<>(db.query(
                "SELECT id,name,prompt,greeting,revision,release_no FROM cc_ai_bot_draft WHERE company_id=? ORDER BY name",
                (rs, row) -> {
                    Draft d = new Draft();
                    d.id = rs.getString("id");
                    d.name = rs.getString("name");
                    d.prompt = rs.getString("prompt");
                    d.greeting = rs.getString("greeting");
                    d.revision = rs.getInt("revision");
                    d.releaseNo = rs.getInt("release_no");
                    return d;
                }, company));
    }

    @GetMapping("/published")
    public CommonResponse<List<Map<String, Object>>> published() {
        Long company = adminAccountInfo().getCompanyId();
        if (!Long.valueOf(1L).equals(company)) return new CommonResponse<>(403, "无机器人路由读取权限", null);
        return new CommonResponse<>(db.queryForList(
                "SELECT d.id AS botId,r.name,r.release_no AS releaseNo " +
                "FROM cc_ai_bot_draft d JOIN cc_ai_bot_release r " +
                "ON r.company_id=d.company_id AND r.bot_id=d.id " +
                "WHERE d.company_id=? ORDER BY r.name,r.release_no DESC", company));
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
            d.releaseNo = db.queryForObject("SELECT release_no FROM cc_ai_bot_draft WHERE company_id=? AND id=?",
                    Integer.class, company, d.id);
            return new CommonResponse<>(d);
        } catch (DuplicateKeyException e) {
            return new CommonResponse<>(409, "机器人名称已存在", null);
        }
    }

    public static class Release extends Draft {
        public long publishedAt;
    }

    @GetMapping("/{id}/releases")
    public CommonResponse<List<Release>> history(@PathVariable("id") String id) {
        Long company = adminAccountInfo().getCompanyId();
        if (!Long.valueOf(1L).equals(company)) return new CommonResponse<>(403, "无发布权限", null);
        return new CommonResponse<>(db.query(
                "SELECT * FROM cc_ai_bot_release WHERE company_id=? AND bot_id=? ORDER BY release_no DESC",
                (rs, row) -> {
                    Release r = new Release();
                    r.id = id;
                    r.name = rs.getString("name");
                    r.prompt = rs.getString("prompt");
                    r.greeting = rs.getString("greeting");
                    r.revision = rs.getInt("revision");
                    r.releaseNo = rs.getInt("release_no");
                    r.publishedAt = rs.getLong("published_at");
                    return r;
                }, company, id));
    }

    @Transactional
    @PostMapping("/{id}/releases")
    public CommonResponse<Integer> publish(@PathVariable("id") String id,
            @RequestParam("revision") int revision, @RequestParam("current") int current,
            @RequestParam(value = "restore", defaultValue = "0") int restore) {
        Long company = adminAccountInfo().getCompanyId();
        if (!Long.valueOf(1L).equals(company)) return new CommonResponse<>(403, "无发布权限", null);
        if (restore < 0 || (restore != 0 && restore >= current))
            return new CommonResponse<>(400, "请选择历史版本", null);
        int changed = db.update("UPDATE cc_ai_bot_draft SET release_no=release_no+1 " +
                "WHERE company_id=? AND id=? AND revision=? AND release_no=?", company, id, revision, current);
        if (changed != 1) return new CommonResponse<>(409, "草稿或发布版本已变化，请重新打开", null);

        // Copy from the locked draft or an immutable release, never from client-supplied text.
        String insert = "INSERT INTO cc_ai_bot_release " +
                "(company_id,bot_id,release_no,revision,name,prompt,greeting,published_at) ";
        int copied;
        if (restore == 0) {
            copied = db.update(insert + "SELECT company_id,id,release_no,revision,name,prompt,greeting,? " +
                    "FROM cc_ai_bot_draft WHERE company_id=? AND id=?", System.currentTimeMillis(), company, id);
        } else {
            copied = db.update(insert + "SELECT company_id,bot_id,?,revision,name,prompt,greeting,? " +
                    "FROM cc_ai_bot_release WHERE company_id=? AND bot_id=? AND release_no=?",
                    current + 1, System.currentTimeMillis(), company, id, restore);
        }
        if (copied != 1) throw new IllegalStateException("Missing bot release source");
        return new CommonResponse<>(current + 1);
    }
}
