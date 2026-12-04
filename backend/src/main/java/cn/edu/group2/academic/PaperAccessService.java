package cn.edu.group2.academic;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.ObjectMapper;

@Service
public class PaperAccessService {
    private final Db db;private final ObjectMapper json;private final WorkIdentity identities;
    private final CatalogReleaseService releases;
    PaperAccessService(Db db,ObjectMapper json,WorkIdentity identities,CatalogReleaseService releases) {this.db=db;this.json=json;this.identities=identities;this.releases=releases;}
    private Map<String,Object> local(String doi,boolean simulated,long revision) {
        var rows=db.rows("SELECT w.id FROM work_revision w WHERE w.type='PAPER' AND w.simulated=? AND w.revision<=? AND (w.valid_to IS NULL OR w.valid_to>?) AND (w.doi=? OR EXISTS(SELECT 1 FROM work_identifier_alias a WHERE a.work_id=w.id AND a.identifier_value=? AND a.revision<=?)) ORDER BY w.id",simulated,revision,revision,doi,doi,revision);
        for(var row:rows) {var value=identities.publicLocal(row.get("id").toString(),revision);if(value!=null) return value;}return null;
    }
    static final Set<String> FIELDS=Set.of("oaSource","oaEvidenceUrl","oaLandingPage","oaPdfUrl","referencesSource","referencesEvidenceUrl","references","referenceTotal");
    static String text(Map<?,?> map,String key) {return Objects.toString(map.get(key),"").strip();}
    static String doiUrl(String doi) {return "https://doi.org/"+URLEncoder.encode(doi,StandardCharsets.UTF_8).replace("+","%20");}
    static void validate(ImportService.WorkInput work) {
        if(!work.details().containsKey("paperAccess")) return;
        if(!work.type().equals("PAPER")||!(work.details().get("paperAccess") instanceof Map<?,?> data)) throw ApiException.bad("论文访问资料须为论文结构化字段");
        if(data.keySet().stream().anyMatch(key->!FIELDS.contains(key))) throw ApiException.bad("论文访问字段不受支持");
        for(String key:List.of("oaSource","referencesSource")) if(data.containsKey(key)&&(!(data.get(key) instanceof String)||text(data,key).length()>200)) throw ApiException.bad("论文来源名称不合法");
        for(String key:List.of("oaEvidenceUrl","oaLandingPage","oaPdfUrl","referencesEvidenceUrl")) {
            if(!data.containsKey(key)) continue;
            if(!(data.get(key) instanceof String)||text(data,key).length()>2000) throw ApiException.bad("论文访问地址过长或类型错误");
            if(!text(data,key).isBlank()) GovernanceService.validUrl(text(data,key));
        }
        boolean oaLink=!text(data,"oaLandingPage").isBlank()||!text(data,"oaPdfUrl").isBlank();
        if(oaLink&&!"OPEN".equals(work.oaStatus())) throw ApiException.bad("OA地址须有已知开放状态");
        if((oaLink||!text(data,"oaSource").isBlank()||!text(data,"oaEvidenceUrl").isBlank())&&(text(data,"oaSource").isBlank()||text(data,"oaEvidenceUrl").isBlank())) throw ApiException.bad("OA状态须注明来源和证据");
        int count=0;
        if(data.containsKey("references")) {
            if(!(data.get("references") instanceof List<?> references)||references.size()>100) throw ApiException.bad("参考文献须为最多100条的列表");
            if(text(data,"referencesSource").isBlank()||text(data,"referencesEvidenceUrl").isBlank()) throw ApiException.bad("参考文献须注明来源和证据");
            var seen=new HashSet<String>();
            for(Object item:references) {
                if(!(item instanceof Map<?,?> reference)||reference.keySet().stream().anyMatch(key->!Set.of("doi","title","citation").contains(key))) throw ApiException.bad("参考文献条目不合法");
                for(String key:List.of("doi","title","citation")) if(reference.containsKey(key)&&(!(reference.get(key) instanceof String)||text(reference,key).length()>(key.equals("citation")?1000:300))) throw ApiException.bad("参考文献文本类型或长度不合法");
                String doi=text(reference,"doi");if(!doi.isBlank()) {doi=ImportService.normalizeDoi(doi);if(!seen.add(doi)) throw ApiException.bad("参考文献DOI重复");}
                if(doi.isBlank()&&text(reference,"title").isBlank()&&text(reference,"citation").isBlank()) throw ApiException.bad("参考文献不能是空条目");count++;
            }
        }
        if(data.containsKey("referenceTotal")) {
            Object value=data.get("referenceTotal");
            if(!(value instanceof Number number)||number.doubleValue()!=number.longValue()||number.longValue()<count||number.longValue()>1_000_000) throw ApiException.bad("参考文献总量不合法");
        }
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object resolve(String value,CatalogService.Query query) {
        releases.requireAvailable(query.revision());
        if(value==null||value.length()>500) throw ApiException.bad("DOI长度不合法");
        String doi=ImportService.normalizeDoi(value);if(doi==null||doi.length()>300) throw ApiException.bad("请提供有效DOI");
        var result=new LinkedHashMap<String,Object>();result.put("doi",doi);result.put("publisherUrl",doiUrl(doi));result.put("revision",query.revision());result.put("dataset",query.dataset());
        result.put("local",local(doi,query.dataset().equals("demo"),query.revision()));
        return result;
    }
    @SuppressWarnings("unchecked")
    Map<String,Object> read(Map<String,Object> work) {
        var details=(Map<String,Object>)work.get("details");var data=details.get("paperAccess") instanceof Map<?,?> m?m:Map.of();
        String doi=Objects.toString(work.get("doi"),"");long revision=((Number)work.get("revision")).longValue();boolean simulated=Boolean.TRUE.equals(work.get("simulated"));
        var result=new LinkedHashMap<String,Object>();result.put("publisherUrl",doi.isBlank()?null:doiUrl(doi));
        result.put("oaStatus",work.get("oaStatus"));for(String key:List.of("oaSource","oaEvidenceUrl","oaLandingPage","oaPdfUrl","referencesSource","referencesEvidenceUrl")) result.put(key,text(data,key));
        var references=new ArrayList<Map<String,Object>>();
        if(data.get("references") instanceof List<?> list) for(Object item:list) {
            var input=(Map<?,?>)item;var ref=new LinkedHashMap<String,Object>();String refDoi=text(input,"doi");if(!refDoi.isBlank()) refDoi=ImportService.normalizeDoi(refDoi);
            ref.put("doi",refDoi);ref.put("title",text(input,"title"));ref.put("citation",text(input,"citation"));ref.put("publisherUrl",refDoi.isBlank()?null:doiUrl(refDoi));
            ref.put("local",refDoi.isBlank()?null:local(refDoi,simulated,revision));references.add(ref);
        }
        result.put("references",references);result.put("referenceTotal",data.get("referenceTotal"));
        boolean partial=data.get("referenceTotal") instanceof Number total&&total.longValue()>references.size();
        result.put("referencesState",!data.containsKey("references")?"UNKNOWN":partial?"PARTIAL":references.isEmpty()?"KNOWN_EMPTY":"AVAILABLE");
        Long citationChecked=null,oaChecked=null,referencesChecked=null;
        // Match the accepted normalized value, not an unrelated later source or a rejected proposal.
        var observations=db.rows("""
            SELECT s.normalized_json,s.fetched_at,MAX(t.created_at) AS seen_at FROM source_record s
            LEFT JOIN source_observation o ON o.source_id=s.id LEFT JOIN import_task t ON t.id=o.task_id AND t.revision<=?
            WHERE (s.work_id=? OR EXISTS(SELECT 1 FROM work_source_link l WHERE l.source_id=s.id AND l.work_id=? AND l.revision<=?)) AND s.accepted=TRUE AND s.revision<=?
            GROUP BY s.id,s.normalized_json,s.fetched_at
            """,revision,work.get("id"),work.get("id"),revision,revision);
        for(var observation:observations) {
            if(observation.get("normalizedJson")==null) continue;
            var normalized=json.readTree(observation.get("normalizedJson").toString());long seen=((Number)observation.get("fetchedAt")).longValue();if(observation.get("seenAt") instanceof Number time) seen=Math.max(seen,time.longValue());
            if(Objects.equals(normalized.path("citationCount").isNull()?null:normalized.path("citationCount").isMissingNode()?null:normalized.path("citationCount").asInt(),work.get("citationCount"))&&Objects.equals(normalized.path("citationSource").asText(""),Objects.toString(work.get("citationSource"),""))) citationChecked=citationChecked==null?seen:Math.max(citationChecked,seen);
            if(normalized.path("details").path("paperAccess").equals(json.valueToTree(data))) {
                if(!text(data,"oaSource").isBlank()&&normalized.path("oaStatus").asText("UNKNOWN").equals(work.get("oaStatus"))) oaChecked=oaChecked==null?seen:Math.max(oaChecked,seen);
                if(data.containsKey("references")) referencesChecked=referencesChecked==null?seen:Math.max(referencesChecked,seen);
            }
        }
        result.put("citationCheckedAt",citationChecked);result.put("oaCheckedAt",oaChecked);result.put("referencesCheckedAt",referencesChecked);
        result.put("notes","时间为匹配当前值的已接受来源最近入库观测，不表示实时核查或保证链接当前可访问。参考文献为引用方向，不能据此推断共著。未提供清单与已知空清单分开；库内链接只匹配同数据集、同目录版本的规范DOI。");
        return result;
    }
}
