package com.voxai.api.web;

import com.voxai.core.entity.AdminUser;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class AiBotReleaseTest {
    @Test
    void snapshotsAreIsolated() {
        DriverManagerDataSource ds = new DriverManagerDataSource("jdbc:h2:mem:bots;MODE=MySQL;DB_CLOSE_DELAY=-1","sa","");
        new ResourceDatabasePopulator(new FileSystemResource("../docs/sql/ai_bot_draft.sql"),
                new FileSystemResource("../docs/sql/ai_bot_release.sql")).execute(ds);
        JdbcTemplate db = new JdbcTemplate(ds);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        AdminUser user = new AdminUser();
        user.setCompanyId(1L);
        AiBotDraftController api = new AiBotDraftController(db) {
            @Override public AdminUser adminAccountInfo() { return user; }
        };
        AiBotDraftController.Draft draft = new AiBotDraftController.Draft();
        draft.name = "助手";
        draft.prompt = "第一版";
        draft.greeting = "您好";
        String id = api.save(draft).getData().id;
        assertEquals(0, api.publish(id, 1, 0, 0).getCode());
        assertEquals(409, api.publish(id, 1, 0, 0).getCode());
        draft.prompt = "第二版";
        api.save(draft);
        assertEquals("第一版", api.history(id).getData().get(0).prompt);
        assertEquals(409, api.publish(id, 1, 1, 0).getCode());
        assertEquals(0, api.publish(id, 2, 1, 0).getCode());
        assertEquals(0, api.publish(id, 2, 2, 1).getCode());
        assertEquals(3, api.history(id).getData().size());
        assertEquals("第一版", api.history(id).getData().get(0).prompt);
        assertEquals("第二版", api.list().getData().get(0).prompt);
        assertEquals(3, api.published().getData().size());
        db.update("DELETE FROM cc_ai_bot_release WHERE release_no=1");
        assertThrows(IllegalStateException.class, () -> tx.execute(t -> api.publish(id, 2, 3, 1)));
        assertEquals(3, api.list().getData().get(0).releaseNo);
        user.setCompanyId(2L);
        assertEquals(403, api.publish(id, 2, 3, 0).getCode());
        assertEquals(403, api.history(id).getCode());
    }
}
