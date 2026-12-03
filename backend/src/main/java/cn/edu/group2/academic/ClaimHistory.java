package cn.edu.group2.academic;

import java.util.*;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class ClaimHistory {
    private final Db db;
    private final ObjectMapper json;
    ClaimHistory(Db db,ObjectMapper json) { this.db=db;this.json=json; }
    void created(String id,String actor) {
        var claim=db.one("SELECT * FROM claim WHERE id=?",id);
        var previous=db.rows("SELECT c.id,c.target_id,c.target_label FROM claim c WHERE c.user_id=? AND c.kind=? AND c.id<>? AND c.state IN ('APPROVED','REJECTED','WITHDRAWN','NO_DATA') ORDER BY c.updated_at DESC,(SELECT MAX(a.sequence_no) FROM audit_event a WHERE a.object_id=c.id) DESC,c.id DESC",claim.get("userId"),claim.get("kind"),id);
        for(var old:previous) {
            boolean same=claim.get("kind").equals("PORTAL_NEW")
                || claim.get("targetId").equals(old.get("targetId"))
                || claim.get("kind").equals("SUPPLEMENT") && sameOutcome(id,old.get("id").toString())
                || claim.get("kind").equals("INDEX") && sameIndex(id,old.get("id").toString())
                || claim.get("kind").equals("INSTITUTION") && InstitutionService.key(claim.get("targetLabel").toString()).equals(InstitutionService.key(old.get("targetLabel").toString()));
            if(same) { db.update("UPDATE claim SET predecessor_id=? WHERE id=?",old.get("id"),id);break; }
        }
        capture(id);
        event(id,actor,"CREATE",null,"DRAFT","创建私有申请");
    }
    void capture(String id) {
        var claim=db.one("SELECT * FROM claim WHERE id=?",id);
        if(db.count("SELECT COUNT(*) FROM claim_material WHERE claim_id=? AND material_version=?",id,claim.get("materialVersion"))>0) return;
        Map<String,Object> details=switch(claim.get("kind").toString()) {
            case "INSTITUTION" -> db.one("SELECT name,english_name,country,website,email_domain,ror_id FROM institution_application WHERE claim_id=?",id);
            case "PORTAL_NEW" -> db.one("SELECT name,institution_id,bio,source_url,orcid,simulated FROM portal_application WHERE claim_id=?",id);
            case "SUPPLEMENT" -> Map.of("work",json.readTree(db.one("SELECT work_json FROM outcome_application WHERE claim_id=?",id).get("workJson").toString()));
            case "CORRECTION" -> {var data=db.one("SELECT base_revision,proposal_json,evidence_url FROM correction_application WHERE claim_id=?",id);data.put("proposal",json.readTree(data.remove("proposalJson").toString()));yield data;}
            case "INDEX" -> Map.of("scope",json.readTree(db.one("SELECT scope_json FROM index_application WHERE claim_id=?",id).get("scopeJson").toString()));
            default -> Map.of();
        };
        db.update("INSERT INTO claim_material(claim_id,material_version,evidence,details_json,created_at) VALUES(?,?,?,?,?)",
            id,claim.get("materialVersion"),claim.get("evidence"),json.writeValueAsString(details),Db.now());
    }
    void event(String id,String actor,String action,String before,String after,String reason) {
        db.update("INSERT INTO claim_event(claim_id,version,actor_id,action,before_state,after_state,reason,created_at) SELECT id,version,?,?,?,?,?,? FROM claim WHERE id=?",
            actor,action,before,after,reason,Db.now(),id);
    }
    void changed(String id,String actor) {
        capture(id);
        String state=db.one("SELECT state FROM claim WHERE id=?",id).get("state").toString();
        event(id,actor,"MATERIAL_UPDATED",state,state,"更新申请材料");
    }
    Object materials(String id) {
        var items=db.rows("SELECT material_version,evidence,details_json,created_at FROM claim_material WHERE claim_id=? ORDER BY material_version",id);
        for(var item:items) item.put("details",json.readTree(item.remove("detailsJson").toString()));
        return items;
    }
    private boolean sameOutcome(String one,String two) {
        var a=json.readValue(db.one("SELECT work_json FROM outcome_application WHERE claim_id=?",one).get("workJson").toString(),ImportService.WorkInput.class);
        var b=json.readValue(db.one("SELECT work_json FROM outcome_application WHERE claim_id=?",two).get("workJson").toString(),ImportService.WorkInput.class);
        return ImportService.normalize(a,OutcomeApplicationService.SOURCE).key().equals(ImportService.normalize(b,OutcomeApplicationService.SOURCE).key());
    }
    private boolean sameIndex(String one,String two) {
        return db.one("SELECT request_key FROM index_application WHERE claim_id=?",one).get("requestKey").equals(db.one("SELECT request_key FROM index_application WHERE claim_id=?",two).get("requestKey"));
    }
}
