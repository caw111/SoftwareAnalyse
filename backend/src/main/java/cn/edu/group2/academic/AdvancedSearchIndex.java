package cn.edu.group2.academic;

import java.text.Normalizer;
import java.util.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;

/** Derived, rebuildable filters. Original source values remain in the immutable record. */
@Component
public class AdvancedSearchIndex {
    public static final String RULE_VERSION="advanced-search-values-v1";
    public static final Map<String,String> FIELD_TYPES=Map.ofEntries(
        Map.entry("publisher","PAPER"),Map.entry("patentInventor","PATENT"),Map.entry("patentApplicant","PATENT"),Map.entry("patentHolder","PATENT"),
        Map.entry("patentNumber","PATENT"),Map.entry("grantBasis","PATENT"),Map.entry("funder","PROJECT"),
        Map.entry("projectNumber","PROJECT"),Map.entry("projectLead","PROJECT"),Map.entry("awardName","AWARD"),Map.entry("awardAuthority","AWARD"),Map.entry("awardObject","AWARD"));
    public static final Set<String> FIELDS=FIELD_TYPES.keySet();
    private final Db db;private final ObjectMapper json;
    AdvancedSearchIndex(Db db,ObjectMapper json) {this.db=db;this.json=json;}
    public static String key(String value) {return Normalizer.normalize(Objects.toString(value,""),Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+"," ").strip();}
    public void index(String workId,long revision) {
        var row=db.one("SELECT type,identifier,authority,venue,details_json,oa_status,oa_fulltext FROM work_revision WHERE id=? AND revision=?",workId,revision);
        JsonNode details=json.readTree(row.get("detailsJson").toString());var fields=new TreeMap<String,Map<String,String>>();
        add(fields,"venue",row.get("venue"));
        switch(row.get("type").toString()) {
            case "PAPER" -> {
                add(fields,"publisher",details,"publisher");
                boolean fulltext="OPEN".equals(row.get("oaStatus"))&&PaperAccessService.hasDirectFullText(details);
                if(!Boolean.valueOf(fulltext).equals(row.get("oaFulltext"))) db.update("UPDATE work_revision SET oa_fulltext=? WHERE id=? AND revision=?",fulltext,workId,revision);
            }
            case "PATENT" -> {
                people(fields,"patentInventor","INVENTOR",workId,revision);
                add(fields,"patentApplicant",details,"applicants","申请人");
                add(fields,"patentHolder",details,"patentees","patentHoldersRaw","权利人");
                add(fields,"patentNumber",row.get("identifier"));
                add(fields,"patentNumber",details,"applicationNumber","applicationNumberRaw","patentNumber","patentNumberRaw","publicationNumber","grantPublicationNumber");
                add(fields,"grantBasis",details,"grantEvidence","authorizationBasis","grantBasis");
            }
            case "PROJECT" -> {
                people(fields,"projectLead","PI",workId,revision);
                add(fields,"funder",row.get("authority"));add(fields,"funder",details,"fundingAgency");
                add(fields,"projectNumber",row.get("identifier"));add(fields,"projectNumber",details,"projectNumber","approvalNumber");
            }
            case "AWARD" -> {
                add(fields,"awardName",details,"awardName");add(fields,"awardAuthority",details,"awardingBody","awardingInstitution");
                people(fields,"awardObject","AWARDEE",workId,revision);
                add(fields,"awardObject",details,"awardeeInstitutions","awardObjects","awardees","recipients");
                // In personal-award notices these are affiliation texts, not organization recipients.
                if(details.path("recipientType").asText("").equals("ORGANIZATION")) add(fields,"awardObject",details,"completionUnitsRaw");
            }
            default -> throw ApiException.bad("未知成果类型，不能构建检索投影");
        }
        db.update("DELETE FROM work_search_value WHERE work_id=? AND revision=?",workId,revision);
        var rows=new ArrayList<Object[]>();for(var field:fields.entrySet()) for(var value:field.getValue().entrySet()) rows.add(new Object[]{workId,revision,field.getKey(),value.getValue(),value.getKey()});
        if(!rows.isEmpty()) db.jdbc.batchUpdate("INSERT INTO work_search_value(work_id,revision,field_name,value_text,value_key) VALUES(?,?,?,?,?)",rows);
        db.update("DELETE FROM work_search_projection WHERE work_id=? AND revision=?",workId,revision);
        db.update("INSERT INTO work_search_projection(work_id,revision,rule_version) VALUES(?,?,?)",workId,revision,RULE_VERSION);
    }
    private void people(Map<String,Map<String,String>> fields,String field,String role,String workId,long revision) {for(var person:db.rows("SELECT name FROM contributor_revision WHERE work_id=? AND revision=? AND role=? ORDER BY position",workId,revision,role)) add(fields,field,person.get("name"));}
    private static void add(Map<String,Map<String,String>> fields,String field,JsonNode details,String... names) {for(String name:names) add(fields,field,details.get(name));}
    private static void add(Map<String,Map<String,String>> fields,String field,Object value) {
        if(value instanceof JsonNode node) {
            if(node.isArray()) {for(var item:node) add(fields,field,item);return;}
            if(!node.isString()) return;value=node.asText();
        }
        if(!(value instanceof String original)||original.isBlank()) return;
        String normalized=key(original);if(normalized.isBlank()) return;
        fields.computeIfAbsent(field,ignored->new LinkedHashMap<>()).putIfAbsent(normalized,original);
    }
}
