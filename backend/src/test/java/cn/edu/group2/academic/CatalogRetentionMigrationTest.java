package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class CatalogRetentionMigrationTest {
    @Test void upgradingExistingReleaseRangeProtectsUnknownTimesWithoutFabricatingHistory() {
        var source=new DriverManagerDataSource("jdbc:h2:mem:retention-upgrade-"+Db.id()+";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1","sa","");
        Flyway.configure().dataSource(source).target("22").load().migrate();var db=new Db(new JdbcTemplate(source));
        db.update("UPDATE catalog_release SET revision=7 WHERE id=1");Flyway.configure().dataSource(source).load().migrate();
        assertNull(db.one("SELECT legacy_protected_until FROM catalog_retention WHERE id=1").get("legacyProtectedUntil"));
        var releases=new CatalogReleaseService(db,168);long before=Db.now();releases.run(new DefaultApplicationArguments());
        long until=db.count("SELECT legacy_protected_until FROM catalog_retention WHERE id=1");assertTrue(until>=before+168*3_600_000L);
        for(long revision=0;revision<=7;revision++) {assertEquals(revision,releases.resolve(revision));assertNull(releases.info(revision).get("publishedAt"));}
        assertEquals(0,db.count("SELECT COUNT(*) FROM catalog_release_history"));assertNull(releases.info(7L).get("expiresAt"));
        var restarted=new CatalogReleaseService(db,1);restarted.run(new DefaultApplicationArguments());assertEquals(until,db.count("SELECT legacy_protected_until FROM catalog_retention WHERE id=1"));
        assertThrows(ApiException.class,()->releases.resolve(8L));
    }
}
