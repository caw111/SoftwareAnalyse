package cn.edu.group2.academic;

import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class WorkIdentity {
    private final Db db;
    WorkIdentity(Db db) {this.db=db;}
    String current(String id) {var rows=db.rows("SELECT target_id FROM work_redirect_current WHERE source_id=?",id);return rows.isEmpty()?id:rows.getFirst().get("targetId").toString();}
    String resolve(String id,long revision) {
        var seen=new HashSet<String>();String at=id;
        while(true) {
            if(!seen.add(at)) throw new IllegalStateException("Cyclic work redirect");
            var rows=db.rows("SELECT target_id FROM work_merge WHERE source_id=? AND revision<=?",at,revision);
            if(rows.isEmpty()) return at;at=rows.getFirst().get("targetId").toString();
        }
    }
    void requireCanonical(String id) {if(!current(id).equals(id)) throw ApiException.conflict("该成果已归并，请核对规范成果 "+current(id));}
    List<Map<String,Object>> byKey(String key) {
        var aliases=db.rows("SELECT work_id FROM work_key_alias WHERE canonical_key=?",key);
        if(!aliases.isEmpty()) return db.rows("SELECT * FROM work WHERE id=?",current(aliases.getFirst().get("workId").toString()));
        var rows=db.rows("SELECT * FROM work WHERE canonical_key=?",key);return rows.isEmpty()?rows:db.rows("SELECT * FROM work WHERE id=?",current(rows.getFirst().get("id").toString()));
    }
    Map<String,Object> publicLocal(String id,long revision) {
        String canonical=resolve(id,revision);var rows=db.rows("SELECT id,title FROM work_revision WHERE id=? AND revision<=? AND (valid_to IS NULL OR valid_to>?) AND lifecycle_state<>'DELETED'",canonical,revision,revision);
        return rows.isEmpty()?null:rows.getFirst();
    }
}
