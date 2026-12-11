package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:catalog-large-statistics;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","management.server.port=0","app.statistics.inline-limit=1","app.crawl.precheck-enabled=false"})
class CatalogLargeStatisticsTest {
    @Autowired Db db;
    @Autowired ImportService imports;
    @Autowired CatalogService catalog;

    @Test void completedDetailsKeepTheSameCatalogVersionAsTheOverview() {
        String field=Db.id();
        long first=publish(field,"first","second");
        var query=catalog.query("","PAPER","","",field,2024,2024,"demo","relevance",0,20,first);
        var overview=catalog.stats(query);
        assertEquals(2L,((Map<?,?>)overview.get("metrics")).get("total"));
        assertEquals(first,overview.get("revision"));

        long next=publish(field,"third");
        var current=catalog.query("","PAPER","","",field,2024,2024,"demo","relevance",0,20,next);
        assertEquals(3L,((Map<?,?>)catalog.stats(current).get("metrics")).get("total"));

        assertTimeoutPreemptively(Duration.ofSeconds(15),()->{
            var result=catalog.stats(query);
            while("PROCESSING".equals(result.get("statisticsStatus"))||"BUSY".equals(result.get("statisticsStatus"))) {
                Thread.sleep(25);
                result=catalog.stats(query);
            }
            assertNull(result.get("statisticsStatus"));
            assertEquals(first,result.get("revision"));
            assertEquals(overview.get("metrics"),result.get("metrics"));
            assertEquals(overview.get("years"),result.get("years"));
            assertEquals(2L,result.get("hotspotDenominator"));
            assertEquals(2L,((Map<?,?>)result.get("coverage")).get("total"));
        });
    }

    private long publish(String field,String... names) {
        var administrator=db.one("SELECT id FROM app_user WHERE username='admin'");
        var admin=new AuthService.Actor(administrator.get("id").toString(),"admin","Admin","ADMIN");
        var works=Arrays.stream(names).map(name->new ImportService.WorkInput("PAPER","Software calibration "+name,"2024",
            "10.91112/"+field+"-"+name,null,null,null,"Repeatable software calibration","Fixture journal",
            2,"Fixture","UNKNOWN",true,name+"-"+field,"https://example.org/fixtures/"+name,
            List.of(new ImportService.Contributor(null,"Fixture author","AUTHOR",null)),List.of(),List.of(field),Map.of())).toList();
        return ((Number)imports.ingest(new ImportService.Batch(Db.id(),"LargeStatisticsFixture",works),admin).get("revision")).longValue();
    }
}
