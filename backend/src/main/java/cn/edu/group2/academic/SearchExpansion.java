package cn.edu.group2.academic;

import java.util.*;
import java.util.regex.Pattern;

final class SearchExpansion {
    private static final Pattern WORD=Pattern.compile("[a-z][a-z0-9+#-]+",Pattern.CASE_INSENSITIVE);
    private static final Set<String> QUESTION_WORDS=Set.of("how","what","why","which","when","can","could","does","should","would","improve","compare","effects","methods");
    private static final List<List<String>> TERMS=List.of(
        List.of("变异测试","mutation testing","mutation analysis"),
        List.of("回归测试","regression testing","regression test selection"),
        List.of("单元测试","unit testing","unit test generation"),
        List.of("软件测试","software testing","test automation"),
        List.of("测试用例生成","test case generation","automated test generation"),
        List.of("故障定位","fault localization","bug localization"),
        List.of("程序修复","program repair","automated program repair"),
        List.of("软件缺陷预测","software defect prediction","bug prediction"),
        List.of("软件演化","software evolution","software maintenance"),
        List.of("代码审查","code review","modern code review"),
        List.of("软件架构","software architecture","software design"),
        List.of("微服务","microservices","microservice architecture"),
        List.of("软件工程","software engineering","software development"),
        List.of("大语言模型","large language models","large language model","LLM"),
        List.of("程序分析","program analysis","static analysis"),
        List.of("持续集成","continuous integration","CI/CD"));

    static List<String> suggest(String input) {
        String text=AdvancedSearchIndex.key(input);
        var result=new LinkedHashSet<String>();
        for(var group:TERMS) {
            if(group.stream().map(AdvancedSearchIndex::key).noneMatch(term->contains(text,term))) continue;
            for(String alternate:group) if(!contains(text,AdvancedSearchIndex.key(alternate))) result.add(alternate);
        }
        return result.stream().limit(12).toList();
    }

    static List<String> externalTerms(String input,List<String> selected) {
        var result=new LinkedHashSet<String>();
        for(String term:selected) if(WORD.matcher(term).find()) result.add(term);
        var words=WORD.matcher(input.toLowerCase(Locale.ROOT));
        while(words.find()&&result.size()<8) {
            String term=words.group();
            if(SearchTerms.isHotspot(term)&&!QUESTION_WORDS.contains(term)) result.add(term);
        }
        if(result.isEmpty()) result.add(input);
        return result.stream().limit(8).toList();
    }

    private static boolean contains(String text,String term) {
        if(term.codePoints().anyMatch(c->Character.UnicodeScript.of(c)==Character.UnicodeScript.HAN)) return text.contains(term);
        return Pattern.compile("(?<![a-z0-9])"+Pattern.quote(term)+"(?![a-z0-9])").matcher(text).find();
    }
    private SearchExpansion() {}
}
