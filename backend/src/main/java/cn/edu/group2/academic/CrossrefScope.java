package cn.edu.group2.academic;

import java.text.Normalizer;
import java.util.*;
import jakarta.validation.constraints.*;
import tools.jackson.databind.JsonNode;

public record CrossrefScope(@NotBlank @Size(max=20) String kind,@NotNull @Size(max=300) String containerTitle,
    @NotNull @Size(max=1000) String paperTitle,@NotNull @Size(max=40) String volume,
    @NotNull @Size(max=40) String issue,@NotNull @Size(max=300) String publisher) {
    void validate(String issn,String doi,Integer from,Integer to) {
        if(!Set.of("PAPER","ISSUE","JOURNAL","CONFERENCE").contains(kind)) throw ApiException.bad("未知定向补采类型");
        if(!doi.isBlank()&&!kind.equals("PAPER")) throw ApiException.bad("DOI定向模式仅用于单篇论文");
        if(kind.equals("PAPER")&&doi.isBlank()&&paperTitle.isBlank()) throw ApiException.bad("无DOI单篇补采须指定标题");
        if(!kind.equals("PAPER")&&issn.isBlank()&&containerTitle.isBlank()) throw ApiException.bad("期刊/会议补采须指定ISSN或容器名称");
        if(kind.equals("ISSUE")&&(from==null||!Objects.equals(from,to)||volume.isBlank()||issue.isBlank())) throw ApiException.bad("期次补采须指定单个出版年度、卷和期");
        if(!kind.equals("ISSUE")&&(!volume.isBlank()||!issue.isBlank())) throw ApiException.bad("卷期条件仅用于期次补采");
    }
    static String key(String value) {return Normalizer.normalize(value,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("(?U)\\s+","");}
    boolean matches(JsonNode item,ImportService.WorkInput work,Map<String,Object> task) {
        if(!CrawlStore.str(task,"doi").isBlank()) return true;
        if(kind.equals("CONFERENCE")&&!item.path("type").asText().equals("proceedings-article")) return false;
        if(Set.of("JOURNAL","ISSUE").contains(kind)&&!item.path("type").asText().equals("journal-article")) return false;
        String issn=CrawlStore.str(task,"issn");
        if(!issn.isBlank()) {
            boolean found=false;for(var value:item.path("ISSN")) if(value.asText().equalsIgnoreCase(issn)) found=true;
            if(!found) return false;
        } else if(!containerTitle.isBlank()) {
            boolean found=key(item.path("event").path("name").asText("")).equals(key(containerTitle));
            for(var value:item.path("container-title")) if(key(value.asText()).equals(key(containerTitle))) found=true;
            if(!found) return false;
        }
        if(kind.equals("PAPER")&&!key(work.title()).equals(key(paperTitle))) return false;
        if(kind.equals("ISSUE")&&(!key(volume).equals(key(item.path("volume").asText("")))||!key(issue).equals(key(item.path("issue").asText(""))))) return false;
        if(!publisher.isBlank()&&!key(publisher).equals(key(item.path("publisher").asText("")))) return false;
        if(task.get("fromPublicationYear")!=null||task.get("toPublicationYear")!=null) {
            if(work.date()==null||work.date().length()<4) return false;
            int year=Integer.parseInt(work.date().substring(0,4));
            if(task.get("fromPublicationYear") instanceof Number from&&year<from.intValue()) return false;
            if(task.get("toPublicationYear") instanceof Number to&&year>to.intValue()) return false;
        }
        return true;
    }
}
