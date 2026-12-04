package cn.edu.group2.academic;

import static org.junit.jupiter.api.Assertions.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:graph-network-tests;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;NON_KEYWORDS=YEAR;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${TEST_DB_USER:sa}","spring.datasource.password=${TEST_DB_PASSWORD:}",
    "app.demo=true","app.demo-count=64","management.server.port=0",
    "app.crawl.worker-enabled=false","app.crawl.precheck-enabled=false"})
class GraphNetworkIntegrationTest {
    @Autowired Db db;
    @Autowired ImportService imports;
    @Autowired ScholarDirectoryService directory;
    @Autowired ObjectMapper json;
    @LocalServerPort int port;
    final HttpClient http=HttpClient.newHttpClient();
    final Map<String,String> people=new LinkedHashMap<>(),names=new HashMap<>();
    AuthService.Actor admin;
    String scope,ia,ib;

    @BeforeEach void fixtures() {
        scope="graph"+UUID.randomUUID().toString().replace("-","");
        admin=new AuthService.Actor(db.one("SELECT id FROM app_user WHERE username='admin'").get("id").toString(),"admin","Admin","ADMIN");
        ia="GI-"+Db.id();ib="GI-"+Db.id();
        db.update("INSERT INTO institution(id,name) VALUES(?,?)",ia,"历史署名机构甲 "+scope);
        db.update("INSERT INTO institution(id,name) VALUES(?,?)",ib,"现任机构乙 "+scope);
    }

    void scholar(String key) {scholar(key,"合成学者 "+key,true);}
    void scholar(String key,String name,boolean demo) {
        String id="GS-"+scope+"-"+key;people.put(key,id);names.put(key,name);
        db.update("INSERT INTO scholar(id,name,institution_id,bio,simulated) VALUES(?,?,?,'共著图固定合成验收资料',?)",id,name,ib,demo);
    }
    void scholars(String... keys) {for(String key:keys)scholar(key);}
    void manyScholars(String prefix,int count) {
        var rows=new ArrayList<Object[]>();
        for(int i=0;i<count;i++) {
            String key=prefix+i,id="GS-"+scope+"-"+key,name="合成学者 "+key;
            people.put(key,id);names.put(key,name);rows.add(new Object[]{id,name,ib});
        }
        db.jdbc.batchUpdate("INSERT INTO scholar(id,name,institution_id,bio,simulated) VALUES(?,?,?,'共著图容量合成验收资料',TRUE)",rows);
    }
    String field(String key) {return scope+"-"+key;}
    ImportService.Contributor person(String key,String type,String institution) {
        String role=switch(type) {case "PATENT"->"INVENTOR";case "PROJECT"->"PI";case "AWARD"->"AWARDEE";default->"AUTHOR";};
        return new ImportService.Contributor(people.get(key),names.get(key),role,institution);
    }
    ImportService.WorkInput work(String key,String type,String date,String field,boolean demo,List<ImportService.Contributor> authors,Map<String,Object> details,long updated) {
        String identifierType=switch(type) {case "PATENT"->"application_number";case "PROJECT"->"approval_number";case "AWARD"->"award_project_number";default->null;};
        var data=new LinkedHashMap<>(details);if(type.equals("PATENT"))data.put("grantEvidence","固定合成授权依据");
        return new ImportService.WorkInput(type,scope+" "+key,date,type.equals("PAPER")?"10.55555/"+scope+"-"+key:null,
            type.equals("PAPER")?null:scope+"-"+key,identifierType,type.equals("PAPER")?null:"GraphSynthetic",
            "固定合成共著关系，仅用于功能验收。","Graph synthetic venue",null,null,"UNKNOWN",demo,
            scope+"-"+key,"https://example.org/graph-fixture/"+scope+"/"+key,authors,List.of(),
            field==null?List.of():List.of(field(field)),data,null,updated);
    }
    ImportService.WorkInput paper(String key,String year,String field,String... authors) {
        return paper(key,year,field,ia,1000L,authors);
    }
    ImportService.WorkInput paper(String key,String year,String field,String institution,long updated,String... authors) {
        return work(key,"PAPER",year,field,true,Arrays.stream(authors).map(key2->person(key2,"PAPER",institution)).toList(),Map.of(),updated);
    }
    long publish(ImportService.WorkInput... works) {return publish(Arrays.asList(works));}
    long publish(List<ImportService.WorkInput> works) {
        assertFalse(works.isEmpty());long revision=-1;
        for(int offset=0;offset<works.size();offset+=200) {
            var task=imports.ingest(new ImportService.Batch(Db.id(),"GraphFixture-"+scope,List.copyOf(works.subList(offset,Math.min(offset+200,works.size())))),admin);
            assertEquals(0,((Number)task.get("conflicts")).intValue(),task.toString());
            revision=((Number)task.get("revision")).longValue();
        }
        return revision;
    }
    long release() {return db.count("SELECT revision FROM catalog_release WHERE id=1");}
    String id(String key) {return db.one("SELECT id FROM work WHERE primary_source_key=?",scope+"-"+key).get("id").toString();}

    Map<String,String> parameters(String... pairs) {
        assertEquals(0,pairs.length%2);var values=new LinkedHashMap<String,String>();
        for(int i=0;i<pairs.length;i+=2)values.put(pairs[i],pairs[i+1]);return values;
    }
    HttpResponse<String> request(String endpoint,long revision,Map<String,String> extra) throws Exception {
        var values=parameters("q",scope,"dataset","demo","revision",Long.toString(revision));values.putAll(extra);
        var pairs=new ArrayList<String>();
        values.forEach((key,value)->pairs.add(URLEncoder.encode(key,StandardCharsets.UTF_8)+"="+URLEncoder.encode(value,StandardCharsets.UTF_8)));
        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+endpoint+"?"+String.join("&",pairs))).timeout(Duration.ofSeconds(60)).GET().build();
        return http.send(request,HttpResponse.BodyHandlers.ofString());
    }
    JsonNode get(String endpoint,long revision,Map<String,String> extra) throws Exception {
        var response=request(endpoint,revision,extra);assertEquals(200,response.statusCode(),response.body());return json.readTree(response.body());
    }
    JsonNode network(long revision,String... pairs) throws Exception {return get("/api/graph",revision,parameters(pairs));}
    JsonNode path(String start,String end,long revision,String... pairs) throws Exception {
        var values=parameters(pairs);values.put("start",people.get(start));values.put("end",people.get(end));return get("/api/graph/path",revision,values);
    }
    JsonNode evidence(String source,String target,long revision,String... pairs) throws Exception {
        var values=parameters(pairs);values.put("source",people.get(source));values.put("target",people.get(target));return get("/api/graph/evidence",revision,values);
    }
    void status(int expected,String endpoint,long revision,String... pairs) throws Exception {
        var response=request(endpoint,revision,parameters(pairs));assertEquals(expected,response.statusCode(),response.body());
        if(expected==422)assertEquals("GRAPH_LIMIT",json.readTree(response.body()).get("code").asText());
    }
    List<String> ids(JsonNode array) {var values=new ArrayList<String>();for(var item:array)values.add(item.get("id").asText());return values;}
    String edgeKey(String a,String b) {return a.compareTo(b)<0?a+"|"+b:b+"|"+a;}
    Map<String,Long> expectedEdges(String... triples) {
        assertEquals(0,triples.length%3);var result=new TreeMap<String,Long>();
        for(int i=0;i<triples.length;i+=3)result.put(edgeKey(people.get(triples[i]),people.get(triples[i+1])),Long.parseLong(triples[i+2]));return result;
    }
    void graph(JsonNode actual,long revision,String dataset,Collection<String> expectedNodes,Map<String,Long> expectedEdges) {
        assertEquals(revision,actual.get("revision").asLong());assertEquals(dataset,actual.get("dataset").asText());
        assertFalse(actual.get("limited").asBoolean());assertFalse(actual.get("displayTruncated").asBoolean());assertTrue(actual.get("graphComplete").asBoolean());
        assertTrue(actual.get("filters").isObject());assertTrue(actual.get("metrics").isObject());
        var actualIds=ids(actual.get("nodes"));assertEquals(actualIds.size(),new HashSet<>(actualIds).size());
        assertEquals(new HashSet<>(expectedNodes.stream().map(people::get).toList()),new HashSet<>(actualIds));
        var actualEdges=new TreeMap<String,Long>();
        for(var edge:actual.get("edges")) {
            String source=edge.get("source").asText(),target=edge.get("target").asText();
            assertNotEquals(source,target);assertTrue(actualIds.contains(source));assertTrue(actualIds.contains(target));
            assertNull(actualEdges.put(edgeKey(source,target),edge.get("weight").asLong()),"duplicate undirected edge");
        }
        assertEquals(expectedEdges,actualEdges);assertEquals(expectedNodes.size(),actual.at("/metrics/nodes").asInt());assertEquals(expectedEdges.size(),actual.at("/metrics/edges").asInt());
    }
    void graph(JsonNode actual,long revision,List<String> nodes,String... edges) {graph(actual,revision,"demo",nodes,expectedEdges(edges));}
    void path(JsonNode actual,long revision,boolean multiple,String... keys) {
        assertTrue(actual.get("found").asBoolean());assertFalse(actual.get("limited").asBoolean());
        assertEquals(revision,actual.get("revision").asLong());assertEquals(multiple,actual.get("multipleShortestPaths").asBoolean());
        var expected=Arrays.stream(keys).map(people::get).toList();assertEquals(expected,ids(actual.get("nodes")));
        assertEquals(keys.length-1,actual.get("hops").asInt());assertEquals(keys.length-1,actual.get("edges").size());
        for(int i=0;i<keys.length-1;i++) {
            var edge=actual.get("edges").get(i);assertEquals(expected.get(i),edge.get("source").asText());assertEquals(expected.get(i+1),edge.get("target").asText());
            assertTrue(edge.get("weight").asLong()>0);assertFalse(edge.get("evidence").isEmpty());
        }
    }
    void noPath(JsonNode actual,long revision) {
        assertFalse(actual.get("found").asBoolean());assertFalse(actual.get("limited").asBoolean());assertFalse(actual.get("multipleShortestPaths").asBoolean());
        assertEquals(revision,actual.get("revision").asLong());assertTrue(actual.get("nodes").isEmpty());assertTrue(actual.get("edges").isEmpty());assertTrue(actual.get("message").asText().contains("当前"));

    }

    @Test void networkCountsDistinctPapersIncludesIsolatesAndKeepsSameNamesIndependent() throws Exception {
        scholar("A","同名作者",true);scholar("B","同名作者",true);scholars("C","D","E","F");
        var cliqueAuthors=new ArrayList<>(List.of(person("A","PAPER",ia),person("B","PAPER",ia),person("C","PAPER",ia),person("A","PAPER",ia)));
        cliqueAuthors.add(new ImportService.Contributor(null,"未确认来源作者","AUTHOR",ia));
        var clique=work("clique","PAPER","2024","core",true,cliqueAuthors,Map.of(),1000L);
        var ref=Map.<String,Object>of("paperAccess",Map.of("references",List.of(Map.of("doi","10.55555/"+scope+"-soloD")),
            "referencesSource","GraphFixture","referencesEvidenceUrl","https://example.org/references/"+scope));
        var citing=work("soloE","PAPER","2024","core",true,List.of(person("E","PAPER",ia)),ref,1000L);
        var unknown=work("unknown","PAPER","2024","core",true,List.of(new ImportService.Contributor(null,"只有未确认作者","AUTHOR",ia)),Map.of(),1000L);
        var works=new ArrayList<>(List.of(clique,paper("ab","2023","core","A","B"),paper("soloD","2024","core","D"),citing,unknown));
        for(String type:List.of("PATENT","PROJECT","AWARD"))
            works.add(work("notpaper"+type,type,"2024","core",true,List.of(person("E",type,ia),person("F",type,ia)),Map.of(),1000L));
        publish(works);
        var duplicate=imports.ingest(new ImportService.Batch(Db.id(),"AnotherSource-"+scope,List.of(clique)),admin);long revision=((Number)duplicate.get("revision")).longValue();
        assertEquals(0,((Number)duplicate.get("conflicts")).intValue());assertEquals(2,db.count("SELECT COUNT(*) FROM source_record WHERE work_id=? AND accepted=TRUE",id("clique")));
        var result=network(revision);graph(result,revision,List.of("A","B","C","D","E"),"A","B","2","A","C","1","B","C","1");
        assertEquals(5,result.at("/metrics/totalPapers").asInt());assertEquals(10,result.at("/metrics/contributions").asInt());
        assertEquals(2,result.at("/metrics/unidentifiedContributions").asInt());assertEquals(1,result.at("/metrics/papersWithoutIdentifiedAuthors").asInt());assertEquals(2,result.at("/metrics/isolatedNodes").asInt());
        var sameNameIds=new HashSet<String>();for(var node:result.get("nodes"))if(node.get("name").asText().equals("同名作者"))sameNameIds.add(node.get("id").asText());
        assertEquals(Set.of(people.get("A"),people.get("B")),sameNameIds);
        noPath(path("D","E",revision),revision);noPath(path("E","F",revision),revision);
        assertEquals(Set.of(id("clique"),id("ab")),new HashSet<>(ids(evidence("A","B",revision).get("items"))));assertEquals(0,evidence("D","E",revision).get("total").asInt());
        scholar("R1","真实范围合成作者甲",false);scholar("R2","真实范围合成作者乙",false);
        long realRevision=publish(work("real","PAPER","2024","core",false,List.of(person("R1","PAPER",ia),person("R2","PAPER",ia)),Map.of(),1000L));
        graph(network(realRevision),realRevision,List.of("A","B","C","D","E"),"A","B","2","A","C","1","B","C","1");
        graph(network(realRevision,"dataset","real"),realRevision,"real",List.of("R1","R2"),expectedEdges("R1","R2","1"));
    }

    @Test void shortestPathIsStableAmongEqualRoutesAndUsesTheFullGraphBeyondSixHops() throws Exception {
        scholars("A","B","C","D","E","F","X");
        long diamond=publish(paper("cd","2024","diamond","C","D"),paper("ac","2024","diamond","A","C"),
            paper("bd","2024","diamond","B","D"),paper("ab","2024","diamond","A","B"),
            paper("ae","2024","diamond","A","E"),paper("ef","2024","diamond","E","F"),paper("fd","2024","diamond","F","D"),paper("x","2024","diamond","X"));
        var shortest=path("A","D",diamond);path(shortest,diamond,true,"A","B","D");assertTrue(shortest.get("message").asText().contains("多个"));
        assertEquals(List.of(id("ab")),ids(shortest.get("edges").get(0).get("evidence")));assertEquals(List.of(id("bd")),ids(shortest.get("edges").get(1).get("evidence")));
        path(path("D","A",diamond),diamond,true,"D","B","A");path(path("A","D",diamond,"sort","title","page","3","size","1"),diamond,true,"A","B","D");
        path(path("A","A",diamond),diamond,false,"A");path(path("X","X",diamond),diamond,false,"X");noPath(path("A","X",diamond),diamond);
        manyScholars("N",9);var chain=new ArrayList<ImportService.WorkInput>();
        for(int i=0;i<7;i++)chain.add(paper("chain"+i,"2024","chain","N"+i,"N"+(i+1)));
        chain.add(paper("chain-isolate","2024","chain","N8"));long revision=publish(chain);
        path(path("N0","N6",revision,"field",field("chain")),revision,false,"N0","N1","N2","N3","N4","N5","N6");
        path(path("N0","N7",revision,"field",field("chain")),revision,false,"N0","N1","N2","N3","N4","N5","N6","N7");
        noPath(path("N0","N8",revision,"field",field("chain")),revision);
        graph(network(revision,"field",field("chain"),"page","4","size","1"),revision,List.of("N0","N1","N2","N3","N4","N5","N6","N7","N8"),
            "N0","N1","1","N1","N2","1","N2","N3","1","N3","N4","1","N4","N5","1","N5","N6","1","N6","N7","1");
    }

    @Test void catalogFiltersAndEvidenceStayOnTheRequestedReleaseAfterAnAuthorUpdate() throws Exception {
        scholars("A","B","C","D");
        long before=publish(paper("ab","2020","old",ia,1000L,"A","B"),paper("bc","2024","new",ib,1000L,"B","C"),paper("d","2024","new",ib,1000L,"D"));
        graph(network(before),before,List.of("A","B","C","D"),"A","B","1","B","C","1");
        graph(network(before,"field",field("old")),before,List.of("A","B"),"A","B","1");graph(network(before,"field",field("new")),before,List.of("B","C","D"),"B","C","1");
        graph(network(before,"from","2021"),before,List.of("B","C","D"),"B","C","1");graph(network(before,"to","2020"),before,List.of("A","B"),"A","B","1");
        graph(network(before,"institution",ia),before,List.of("A","B"),"A","B","1");graph(network(before,"scholar",people.get("A")),before,List.of("A","B"),"A","B","1");
        graph(network(before,"scholar",people.get("A"),"institution",ia),before,List.of("A","B"),"A","B","1");graph(network(before,"scholar",people.get("A"),"institution",ib),before,List.of());
        graph(network(before,"q",scope+" bc"),before,List.of("B","C"),"B","C","1");noPath(path("A","C",before,"from","2021"),before);
        assertEquals(0,evidence("A","B",before,"from","2021").get("total").asInt());assertEquals(List.of(id("ab")),ids(evidence("A","B",before,"institution",ia).get("items")));
        String stable=id("bc");long after=publish(paper("bc","2025","replacement",ib,2000L,"B","D"));
        assertTrue(after>before);assertEquals(stable,id("bc"));graph(network(after),after,List.of("A","B","D"),"A","B","1","B","D","1");
        graph(network(before,"sort","title","size","3"),before,List.of("A","B","C","D"),"A","B","1","B","C","1");
        graph(network(before,"venue","Graph synthetic venue"),before,List.of("A","B","C","D"),"A","B","1","B","C","1");
        path(path("A","C",before),before,false,"A","B","C");noPath(path("A","C",after),after);noPath(path("A","D",before),before);path(path("A","D",after),after,false,"A","B","D");
        assertEquals(List.of(stable),ids(evidence("B","C",before).get("items")));assertEquals(0,evidence("B","C",after).get("total").asInt());
        assertEquals(2024,evidence("B","C",before).get("items").get(0).get("year").asInt());assertEquals(List.of(stable),ids(evidence("B","D",after,"field",field("replacement")).get("items")));
        graph(network(after,"field",field("new")),after,List.of("D"));
    }

    @Test void scholarsCreatedAfterAReleaseAreUnavailableThereEvenForZeroHopRequests() throws Exception {
        scholar("A");long before=publish(paper("a","2024","future","A"));
        String future="GS-"+scope+"-F";people.put("F",future);names.put("F","后续登记学者");
        directory.create(future,names.get("F"),ia,"固定合成人物创建版本验收",true,admin);long after=release();assertTrue(after>before);

        status(404,"/api/graph/path",before,"start",future,"end",future);status(404,"/api/graph/path",before,"start",people.get("A"),"end",future);
        status(404,"/api/graph/evidence",before,"source",people.get("A"),"target",future);
        var zero=path("F","F",after);path(zero,after,false,"F");assertFalse(zero.get("startInGraph").asBoolean());assertFalse(zero.get("endInGraph").asBoolean());
        graph(network(before),before,List.of("A"));graph(network(after),after,List.of("A"));noPath(path("A","F",after),after);
        status(400,"/api/graph/evidence",after,"source",people.get("A"),"target",people.get("A"));status(400,"/api/graph/path",after,"start","","end",people.get("A"));
        status(404,"/api/graph/path",after,"start",people.get("A"),"end",people.get("A"),"dataset","real");
    }

    @Test void allTwentyFiveEvidencePapersArePagedAtFourAndPathRetainsItsPreview() throws Exception {
        scholars("A","B","C");var works=new ArrayList<ImportService.WorkInput>();
        for(int i=0;i<25;i++)works.add(paper("e"+i,Integer.toString(2000+i),i%2==0?"even":"odd","A","B"));
        works.add(paper("ac","2025","other","A","C"));works.add(work("project","PROJECT","2025","even",true,List.of(person("A","PROJECT",ia),person("B","PROJECT",ia)),Map.of(),1000L));
        publish(works);var duplicate=imports.ingest(new ImportService.Batch(Db.id(),"EvidenceOtherSource-"+scope,List.of(works.getFirst())),admin);long revision=((Number)duplicate.get("revision")).longValue();
        graph(network(revision,"size","4","page","3"),revision,List.of("A","B","C"),"A","B","25","A","C","1");
        var expected=IntStream.iterate(24,i->i>=0,i->i-1).mapToObj(i->id("e"+i)).toList();var combined=new ArrayList<String>();
        for(int page=0;page<7;page++) {
            var result=evidence("A","B",revision,"page",Integer.toString(page),"size","4");
            assertEquals(25,result.get("total").asInt());assertEquals(page,result.get("page").asInt());assertEquals(4,result.get("size").asInt());assertEquals(revision,result.get("revision").asLong());
            assertEquals(people.get("A"),result.get("source").asText());assertEquals(people.get("B"),result.get("target").asText());assertFalse(result.get("orderDescription").asText().isBlank());
            var actual=ids(result.get("items"));assertEquals(expected.subList(page*4,Math.min(page*4+4,25)),actual);combined.addAll(actual);
        }
        assertEquals(expected,combined);assertEquals(25,new HashSet<>(combined).size());assertTrue(evidence("A","B",revision,"page","7","size","4").get("items").isEmpty());
        assertEquals(expected.subList(4,8),ids(evidence("B","A",revision,"page","1","size","4").get("items")));
        var deep=evidence("A","B",revision,"page","101","size","100");assertEquals(25,deep.get("total").asInt());assertTrue(deep.get("items").isEmpty());
        var selected=path("A","B",revision);path(selected,revision,false,"A","B");var edge=selected.get("edges").get(0);
        assertEquals(25,edge.get("weight").asInt());assertTrue(edge.get("evidenceTruncated").asBoolean());assertEquals(expected.subList(0,20),ids(edge.get("evidence")));
        var filtered=evidence("A","B",revision,"to","2010","size","4","page","2");
        assertEquals(11,filtered.get("total").asInt());assertEquals(List.of(id("e2"),id("e1"),id("e0")),ids(filtered.get("items")));
        assertEquals(13,evidence("A","B",revision,"field",field("even")).get("total").asInt());assertEquals(0,evidence("B","C",revision).get("total").asInt());
        for(String[] invalid:List.of(new String[]{"page","-1"},new String[]{"size","0"},new String[]{"size","101"}))
            status(400,"/api/graph/evidence",revision,"source",people.get("A"),"target",people.get("B"),invalid[0],invalid[1]);
    }

    @Test void twoThousandNodesAreCompleteAndTheNextNodeRejectsTheWholeGraph() throws Exception {
        manyScholars("N",2001);var works=new ArrayList<ImportService.WorkInput>();var expected=new TreeMap<String,Long>();
        for(int i=0;i<1000;i++) {String a="N"+(2*i),b="N"+(2*i+1);works.add(paper("pair"+i,"2024","nodes",a,b));expected.put(edgeKey(people.get(a),people.get(b)),1L);}
        long before=publish(works);var nodes=IntStream.range(0,2000).mapToObj(i->"N"+i).toList();graph(network(before),before,"demo",nodes,expected);
        path(path("N0","N1",before),before,false,"N0","N1");noPath(path("N0","N1999",before),before);long after=publish(paper("overflow-node","2024","nodes","N2000"));
        status(422,"/api/graph",after);status(422,"/api/graph/path",after,"start",people.get("N0"),"end",people.get("N1"));
        graph(network(before,"sort","title"),before,"demo",nodes,expected);assertEquals(1,evidence("N0","N1",after,"size","4").get("total").asInt());
    }

    @Test void tenThousandEdgesAreCompleteAndTheNextEdgeRejectsTheWholeGraph() throws Exception {
        manyScholars("K",141);manyScholars("E",131);var clique=IntStream.range(0,141).mapToObj(i->"K"+i).toArray(String[]::new);
        var works=new ArrayList<ImportService.WorkInput>();works.add(paper("clique","2024","edges",clique));var expected=new TreeMap<String,Long>();
        for(int i=0;i<141;i++)for(int j=i+1;j<141;j++)expected.put(edgeKey(people.get("K"+i),people.get("K"+j)),1L);
        for(int i=0;i<130;i++) {works.add(paper("spoke"+i,"2024","edges","K0","E"+i));expected.put(edgeKey(people.get("K0"),people.get("E"+i)),1L);}
        assertEquals(10000,expected.size());long before=publish(works);var nodes=new ArrayList<String>(Arrays.asList(clique));IntStream.range(0,130).forEach(i->nodes.add("E"+i));
        graph(network(before),before,"demo",nodes,expected);path(path("E0","E129",before),before,false,"E0","K0","E129");long after=publish(paper("overflow-edge","2024","edges","K0","E130"));
        status(422,"/api/graph",after);status(422,"/api/graph/path",after,"start",people.get("K0"),"end",people.get("K1"));
        graph(network(before,"sort","title"),before,"demo",nodes,expected);assertEquals(1,evidence("K0","K1",after,"size","4").get("total").asInt());
    }
}
