package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=jdbc:h2:mem:institutionbootstrap;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR",
    "spring.datasource.username=sa","spring.datasource.password=","management.server.port=0",
    "app.demo=false","app.admin-password=LocalInstitutionTestOnly!", "app.initialize-institutions=false",
    "app.crawl.worker-enabled=false","app.crawl.precheck-enabled=false"})
class InstitutionBootstrapTest {
    @Autowired Db db;
    @Autowired Bootstrap bootstrap;
    @Autowired InstitutionDirectoryService directory;

    @Test void existingPlatformGetsVersionedInstitutionsOnlyOnce() {
        assertEquals(0,db.count("SELECT COUNT(*) FROM institution"));
        db.update("INSERT INTO scholar VALUES('existing','Existing',NULL,'',FALSE)");
        long before=db.count("SELECT revision FROM catalog_release WHERE id=1");
        org.springframework.test.util.ReflectionTestUtils.setField(bootstrap,"initializeInstitutions",true);
        bootstrap.run(null);
        var profile=directory.current("INST-THU");
        assertEquals("清华大学",profile.get("name"));
        assertEquals("Tsinghua University",profile.get("englishName"));
        assertEquals("INST-THU",directory.requireSelectable("INST-THU"));
        assertThrows(ApiException.class,()->directory.profile("INST-THU",before));
        bootstrap.run(null);
        assertEquals(10,db.count("SELECT COUNT(*) FROM institution"));
        assertEquals(10,db.count("SELECT COUNT(*) FROM institution_change WHERE action='REGISTER' AND evidence_url LIKE 'https://%'"));
        assertEquals(10,db.count("SELECT COUNT(*) FROM audit_event WHERE action='INSTITUTION_REGISTER'"));
        assertEquals(before+10,db.count("SELECT revision FROM catalog_release WHERE id=1"));
        assertEquals(1,db.count("SELECT COUNT(*) FROM scholar WHERE id='existing' AND institution_id IS NULL"));
    }
}
