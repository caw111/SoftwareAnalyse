package cn.edu.group2.academic;

import java.util.*;
import java.util.regex.Pattern;

final class BooleanSearch {
    private static final Pattern TOKEN=Pattern.compile("\"[^\"]*\"|[()]|[^\\s()\"]+",Pattern.UNICODE_CHARACTER_CLASS);
    record Match(String sql,List<Object> arguments,List<String> positiveTerms) {}

    static Match parse(String expression) {
        if(expression.length()>500) throw ApiException.bad("布尔表达式最多 500 字");
        var tokens=new ArrayList<String>();
        var matcher=TOKEN.matcher(expression);
        int end=0;
        while(matcher.find()) {
            if(!expression.substring(end,matcher.start()).isBlank()) throw syntax("引号必须成对使用");
            tokens.add(matcher.group());end=matcher.end();
        }
        if(!expression.substring(end).isBlank()) throw syntax("引号必须成对使用");
        var parser=new BooleanSearch(tokens);
        String sql=parser.or(false,0);
        if(parser.at!=tokens.size()) throw syntax("请在检索项之间加 AND 或 OR，并检查括号");
        return new Match(sql,List.copyOf(parser.arguments),List.copyOf(parser.positive));
    }

    private final List<String> tokens;
    private final List<Object> arguments=new ArrayList<>();
    private final Set<String> positive=new LinkedHashSet<>(),terms=new HashSet<>();
    private int at,operands;
    private BooleanSearch(List<String> tokens) {this.tokens=tokens;}
    private boolean take(String value) {
        if(at==tokens.size()||!tokens.get(at).equalsIgnoreCase(value)) return false;
        at++;return true;
    }
    private String or(boolean inverted,int depth) {
        var branches=new ArrayList<String>();
        branches.add(and(inverted,depth));
        while(take("OR")) branches.add(and(inverted,depth));
        return "("+String.join(" OR ",branches)+")";
    }
    private String and(boolean inverted,int depth) {
        var branches=new ArrayList<String>();
        branches.add(operand(inverted,depth));
        while(take("AND")) branches.add(operand(inverted,depth));
        return "("+String.join(" AND ",branches)+")";
    }
    private String operand(boolean inverted,int depth) {
        if(depth>12) throw syntax("括号和 NOT 最多嵌套 12 层");
        if(take("NOT")) return "NOT ("+operand(!inverted,depth+1)+")";
        if(take("(")) {
            String inner=or(inverted,depth+1);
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
        var checks=new ArrayList<String>();
        for(String word:words) {
            checks.add("(w.id,w.revision) IN (SELECT t.work_id,t.revision FROM search_term t WHERE t.term=?)");
            arguments.add(word);
        }
        if(phrase) {
            String literal="%"+value.toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";
            checks.add("(LOWER(w.title) LIKE ? ESCAPE '!' OR LOWER(w.abstract_text) LIKE ? ESCAPE '!')");
            arguments.add(literal);arguments.add(literal);
        }
        return "("+String.join(" AND ",checks)+")";
    }
    private static ApiException syntax(String message) {return ApiException.bad("布尔检索："+message);}
}
