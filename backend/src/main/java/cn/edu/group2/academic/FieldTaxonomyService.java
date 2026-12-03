package cn.edu.group2.academic;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class FieldTaxonomyService {
    public static final String UNCLASSIFIED="__UNCLASSIFIED__";
    public static final int MAX_NODES=500,MAX_DEPTH=20;
    private final Db db;private final ImportService audit;
    FieldTaxonomyService(Db db,ImportService audit) {this.db=db;this.audit=audit;}
    public record Node(@NotBlank @Size(max=100) String name,@Size(max=100) String parent) {}
    public record Replace(@NotNull @Min(0) Long baseRevision,@NotBlank @Size(max=200) String sourceName,
        @NotBlank @Size(max=2048) String sourceUrl,@NotBlank @Size(max=2000) String reason,
        @NotNull @Size(max=MAX_NODES) List<@NotNull @Valid Node> nodes) {}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object tree(Long revision) {
        long latest=db.count("SELECT revision FROM catalog_release WHERE id=1"),requested=revision==null?latest:revision;
        if(requested<0||requested>latest) throw new ApiException(410,"RELEASE_UNAVAILABLE","指定分类目录版本不存在，请重新载入");
        long taxonomy=db.count("SELECT COALESCE(MAX(revision),0) FROM field_taxonomy_release WHERE revision<=?",requested);
        var releases=db.rows("SELECT source_name,source_url,reason,created_at FROM field_taxonomy_release WHERE revision=?",taxonomy);
        var result=new LinkedHashMap<String,Object>();result.put("catalogRevision",requested);result.put("taxonomyRevision",taxonomy);
        result.put("nodes",db.rows("SELECT n.name,n.parent,r.source_name,r.source_url FROM field_taxonomy_node n JOIN field_taxonomy_release r ON r.revision=n.revision WHERE n.revision=? ORDER BY n.name",taxonomy));
        result.put("sourceName",releases.isEmpty()?"":releases.getFirst().get("sourceName"));result.put("sourceUrl",releases.isEmpty()?"":releases.getFirst().get("sourceUrl"));result.put("reason",releases.isEmpty()?"":releases.getFirst().get("reason"));
        if(!releases.isEmpty()) result.put("createdAt",releases.getFirst().get("createdAt"));return result;
    }
    @Transactional
    public Object replace(Replace input,AuthService.Actor actor) {
        actor.admin();
        if(input==null||input.baseRevision()==null||input.baseRevision()<0||input.sourceName()==null||input.sourceName().isBlank()||input.sourceName().length()>200||input.sourceUrl()==null||input.sourceUrl().length()>2048||input.reason()==null||input.reason().isBlank()||input.reason().length()>2000||input.nodes()==null||input.nodes().size()>MAX_NODES) throw ApiException.bad("分类树需提供目录版本、来源、理由及最多500个节点");
        GovernanceService.validUrl(input.sourceUrl());
        var nodes=normalize(input.nodes());var depths=depths(nodes);
        long release=db.count("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
        if(release!=input.baseRevision()) throw ApiException.conflict("公开目录已变化，请重新载入分类树并核对后提交");
        long previous=db.count("SELECT COALESCE(MAX(revision),0) FROM field_taxonomy_release WHERE revision<=?",release),next=release+1;
        db.update("INSERT INTO field_taxonomy_release(revision,source_name,source_url,reason,created_by,created_at) VALUES(?,?,?,?,?,?)",next,input.sourceName().strip(),input.sourceUrl().strip(),input.reason().strip(),actor.id(),Db.now());
        var ordered=nodes.keySet().stream().sorted(Comparator.<String>comparingInt(depths::get).thenComparing(Comparator.naturalOrder())).toList();
        // Parents precede children so both databases can enforce the composite self-reference immediately.
        for(String name:ordered) db.update("INSERT INTO field_taxonomy_node(revision,name,parent) VALUES(?,?,?)",next,name,nodes.get(name));
        var closure=new ArrayList<Object[]>();
        for(String descendant:ordered) {String ancestor=descendant;int distance=0;while(ancestor!=null) {closure.add(new Object[]{next,ancestor,descendant,distance++});ancestor=nodes.get(ancestor);}}
        if(!closure.isEmpty()) db.jdbc.batchUpdate("INSERT INTO field_taxonomy_closure(revision,ancestor,descendant,depth) VALUES(?,?,?,?)",closure);
        audit.audit(actor.id(),"field-taxonomy","FIELD_TAXONOMY_REPLACED",Long.toString(previous),Long.toString(next),input.reason().strip());
        db.update("UPDATE catalog_release SET revision=? WHERE id=1",next);return tree(next);
    }
    private static Map<String,String> normalize(List<Node> input) {
        var nodes=new LinkedHashMap<String,String>();var normalized=new HashSet<String>();
        for(var node:input) {
            if(node==null||node.name()==null||node.name().isBlank()||node.name().length()>100||node.parent()!=null&&node.parent().length()>100) throw ApiException.bad("分类节点及父节点名称须为1至100字");
            String name=node.name().strip(),parent=node.parent()==null||node.parent().isBlank()?null:node.parent().strip(),key=InstitutionService.key(name);
            if(name.codePoints().anyMatch(Character::isISOControl)||parent!=null&&parent.codePoints().anyMatch(Character::isISOControl)) throw ApiException.bad("分类名称须为单行文本，不能包含控制字符");
            if(key.isEmpty()||key.equals(InstitutionService.key(UNCLASSIFIED))) throw ApiException.bad("未分类为专用筛选状态，不能作为分类树节点");
            if(!normalized.add(key)) throw ApiException.bad("分类节点名称重复，请使用唯一名称");nodes.put(name,parent);
        }
        for(var node:nodes.entrySet()) if(node.getValue()!=null&&!nodes.containsKey(node.getValue())) throw ApiException.bad("分类父节点不存在："+node.getValue());return nodes;
    }
    private static Map<String,Integer> depths(Map<String,String> nodes) {
        var depths=new HashMap<String,Integer>();
        for(String name:nodes.keySet()) {
            var visited=new HashSet<String>();String current=name;
            while(current!=null) {if(!visited.add(current)) throw ApiException.bad("分类树不能包含循环");if(visited.size()>MAX_DEPTH) throw ApiException.bad("分类树最多20层");current=nodes.get(current);}
            depths.put(name,visited.size());
        }
        return depths;
    }
}
