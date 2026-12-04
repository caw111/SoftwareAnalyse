package cn.edu.group2.academic;

import java.util.*;
import org.springframework.jdbc.core.ArgumentPreparedStatementSetter;
import org.springframework.jdbc.core.RowCallbackHandler;

final class CatalogHotspots {
    private CatalogHotspots() {}

    /** Fold one row per visible work, using the same title/abstract token rules as the search index. */
    static void collect(Db db,CatalogService.Filter scope,Map<String,Object> result) {
        var totals=new HashMap<String,Long>();
        var byYear=new TreeMap<Integer,Map<String,Long>>(Comparator.nullsLast(Integer::compareTo));
        var sampleSizes=new HashMap<Integer,Long>();
        String sql="SELECT w.year,w.title,w.abstract_text FROM work_revision w JOIN search_document d ON d.work_id=w.id AND d.revision=w.revision WHERE d.text_present=TRUE AND "+scope.sql();
        db.jdbc.query(connection->{
            var statement=connection.prepareStatement(sql);
            new ArgumentPreparedStatementSetter(scope.args().toArray()).setValues(statement);
            statement.setFetchSize(256);
            return statement;
        },(RowCallbackHandler) row->{
            Integer year=row.getObject(1,Integer.class);
            sampleSizes.merge(year,1L,Long::sum);
            var annual=byYear.computeIfAbsent(year,unused->new HashMap<>());
            var terms=new HashSet<>(SearchTerms.tokens(row.getString(2)));
            terms.addAll(SearchTerms.tokens(row.getString(3)));
            for(String term:terms) if(SearchTerms.isHotspot(term)) {
                totals.merge(term,1L,Long::sum);
                annual.merge(term,1L,Long::sum);
            }
        });
        long denominator=sampleSizes.values().stream().mapToLong(Long::longValue).sum();
        var leaders=totals.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed()
            .thenComparing(Map.Entry.comparingByKey())).limit(20).toList();
        var hotspots=new ArrayList<Map<String,Object>>();
        for(var leader:leaders) hotspots.add(Map.of("term",leader.getKey(),"count",leader.getValue(),"share",leader.getValue().doubleValue()/denominator));
        var trend=new ArrayList<Map<String,Object>>();
        var buckets=new ArrayList<Map<String,Object>>();
        var terms=leaders.stream().map(Map.Entry::getKey).sorted().toList();
        byYear.forEach((year,annual)->{
            var bucket=new LinkedHashMap<String,Object>();
            bucket.put("year",year);bucket.put("denominator",sampleSizes.get(year));buckets.add(bucket);
            for(String term:terms) if(annual.containsKey(term)) {
                var point=new LinkedHashMap<String,Object>();
                point.put("year",year);point.put("term",term);point.put("count",annual.get(term));trend.add(point);
            }
        });
        result.put("hotspots",hotspots);result.put("hotspotDenominator",denominator);
        result.put("hotspotTrend",trend);result.put("hotspotBuckets",buckets);
        result.put("hotspotRule",SearchTerms.VERSION+"/title-and-abstract/document-frequency/no-prediction");
    }
}
