package cn.edu.group2.academic;

import java.util.*;
import java.util.regex.Pattern;

final class BooleanSearch {
    private static final Pattern TOKEN=Pattern.compile("\"[^\"]*\"|[()]|[^\\s()\"]+",Pattern.UNICODE_CHARACTER_CLASS);
    record Match(String sql,List<Object> arguments,List<String> positiveTerms) {}
    private record Clause(String sql,List<Object> arguments,boolean complement) {}

    static Match parse(String expression) {return parse(expression,false);}
    static Match parse(String expression,boolean postgres) {
        if(expression.length()>500) throw ApiException.bad("布尔表达式最多 500 字");
        var tokens=new ArrayList<String>();
        var matcher=TOKEN.matcher(expression);
        int end=0;
        while(matcher.find()) {
            if(!expression.substring(end,matcher.start()).isBlank()) throw syntax("引号必须成对使用");
            tokens.add(matcher.group());end=matcher.end();
        }
        if(!expression.substring(end).isBlank()) throw syntax("引号必须成对使用");
        var parser=new BooleanSearch(tokens,postgres);
        var expressionScope=parser.or(false,0);
        if(parser.at!=tokens.size()) throw syntax("请在检索项之间加 AND 或 OR，并检查括号");
        String sql=expressionScope.sql();
        if(postgres) {
            if(expressionScope.complement()) sql="SELECT work_id,revision FROM search_document EXCEPT ("+sql+")";
            sql="(w.id,w.revision) IN ("+sql+")";
        }
        return new Match(sql,List.copyOf(expressionScope.arguments()),List.copyOf(parser.positive));
    }

    private final List<String> tokens;
    private final boolean postgres;
    private final Set<String> positive=new LinkedHashSet<>(),terms=new HashSet<>();
    private int at,operands;
    private BooleanSearch(List<String> tokens,boolean postgres) {this.tokens=tokens;this.postgres=postgres;}
    private boolean take(String value) {
        if(at==tokens.size()||!tokens.get(at).equalsIgnoreCase(value)) return false;
        at++;return true;
    }
    private Clause or(boolean inverted,int depth) {
        var result=and(inverted,depth);
        while(take("OR")) result=combine(result,and(inverted,depth),false);
        return result;
    }
    private Clause and(boolean inverted,int depth) {
        var result=operand(inverted,depth);
        while(take("AND")) result=combine(result,operand(inverted,depth),true);
        return result;
    }
    private Clause operand(boolean inverted,int depth) {
        if(depth>12) throw syntax("括号和 NOT 最多嵌套 12 层");
        if(take("NOT")) {
            var inner=operand(!inverted,depth+1);
            return postgres?new Clause(inner.sql(),inner.arguments(),!inner.complement()):new Clause("NOT ("+inner.sql()+")",inner.arguments(),false);
        }
        if(take("(")) {
            var inner=or(inverted,depth+1);
            if(!take(")")) throw syntax("缺少右括号");
            return inner;
        }
        if(at==tokens.size()) throw syntax("缺少检索词");
        String token=tokens.get(at++);
        if(Set.of("AND","OR",")").contains(token.toUpperCase(Locale.ROOT))) throw syntax("缺少检索词");
        boolean phrase=token.startsWith("\"");
        String value=phrase?token.substring(1,token.length()-1).strip():token;
        var words=SearchTerms.query(value);
        if(words.isEmpty()) throw syntax("检索词须包含文字或数字");
        terms.addAll(words);
        if(++operands>16||terms.size()>40) throw syntax("表达式最多包含 16 个检索项和 40 个不同词项");
        if(!inverted) positive.addAll(words);
        var arguments=new ArrayList<Object>();
        var checks=new ArrayList<String>();
        for(String word:words) {
            String posting="SELECT t.work_id,t.revision FROM search_term t WHERE t.term=?";
            checks.add(postgres?posting:"(w.id,w.revision) IN ("+posting+")");
            arguments.add(word);
        }
        String sql=postgres?String.join(" INTERSECT ",checks):"("+String.join(" AND ",checks)+")";
        if(phrase) {
            String literal="%"+value.toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";
            String predicate="(LOWER(%s.title) LIKE ? ESCAPE '!' OR LOWER(%s.abstract_text) LIKE ? ESCAPE '!')";
            if(postgres) {
                sql="SELECT candidate.work_id,candidate.revision FROM ("+sql+") candidate CROSS JOIN LATERAL ("+
                    "SELECT 1 FROM work_revision phrase WHERE phrase.id=candidate.work_id AND phrase.revision=candidate.revision AND "+
                    predicate.formatted("phrase","phrase")+" OFFSET 0) AS matched";
            } else sql="("+sql+" AND "+predicate.formatted("w","w")+")";
            arguments.add(literal);arguments.add(literal);
        }
        return new Clause(sql,arguments,false);
    }
    private Clause combine(Clause a,Clause b,boolean conjunction) {
        if(!postgres) return join(a,b,conjunction?"AND":"OR",false);
        // Apply set difference for a negated branch so a selective AND NOT never scans the whole catalogue.
        if(a.complement()!=b.complement()) {
            var positive=a.complement()?b:a;
            var negative=a.complement()?a:b;
            return conjunction?join(positive,negative,"EXCEPT",false):join(negative,positive,"EXCEPT",true);
        }
        boolean intersection=conjunction!=a.complement();
        return join(a,b,intersection?"INTERSECT":"UNION",a.complement());
    }
    private static Clause join(Clause left,Clause right,String operator,boolean complement) {
        var args=new ArrayList<>(left.arguments());args.addAll(right.arguments());
        return new Clause("(("+left.sql()+") "+operator+" ("+right.sql()+"))",args,complement);
    }
    private static ApiException syntax(String message) {return ApiException.bad("布尔检索："+message);}
}
