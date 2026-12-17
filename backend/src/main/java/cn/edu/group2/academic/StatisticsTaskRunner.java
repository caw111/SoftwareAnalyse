package cn.edu.group2.academic;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class StatisticsTaskRunner {
    private final StatisticsTaskService tasks;
    private final CatalogService catalog;
    private final ObjectMapper json;
    private final boolean enabled;

    StatisticsTaskRunner(StatisticsTaskService tasks,CatalogService catalog,ObjectMapper json,
                         @Value("${app.statistics.worker-enabled:true}") boolean enabled) {
        this.tasks=tasks;this.catalog=catalog;this.json=json;this.enabled=enabled;
    }

    @Scheduled(fixedDelayString="${app.statistics.poll-ms:2000}")
    public void tick() {
        if(enabled) executeOne();
    }

    @Scheduled(initialDelay=15000,fixedDelayString="${app.statistics.snapshot-poll-ms:60000}")
    public void refreshSnapshots() {
        if(enabled) catalog.refreshStatistics(15*60_000L);
    }

    boolean executeOne() {
        var lease=tasks.claimNext();
        if(lease==null) return false;
        try {
            var query=json.readValue(lease.queryJson(),CatalogService.Query.class);
            var result=catalog.freshStatistics(query);
            tasks.complete(lease,query,result);
        } catch(ApiException ex) {
            tasks.fail(lease,ex.code,ex.getMessage());
        } catch(RuntimeException ex) {
            LoggerFactory.getLogger(getClass()).warn("Statistics task {} failed",lease.id(),ex);
            tasks.fail(lease,"STATISTICS_BUILD_FAILED","统计重建失败，可在任务记录中重试");
        }
        return true;
    }
}
