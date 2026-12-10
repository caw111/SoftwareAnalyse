package cn.edu.group2.academic;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

final class SearchExpansion {
    static final String VERSION="zh-en-v1";
    static final int MAX_ALTERNATIVES=4;
    static final int MAX_VARIANT_LENGTH=160;
    private static final Pattern SEPARATORS=Pattern.compile("[\\s\\p{Pd}]+");
    private static final List<List<String>> CONCEPTS=List.of(
        List.of("odor detection","odour detection","气味检测","异味检测"),
        List.of("code smell detection","代码异味检测","代码坏味道检测","代码臭味检测"),
        List.of("machine learning","机器学习"),
        List.of("deep learning","深度学习"),
        List.of("large language model","大语言模型"),
        List.of("neural network","神经网络"),
        List.of("computer vision","计算机视觉")
    );
    private static final Map<String,List<String>> GLOSSARY=new HashMap<>();
    private static final Pattern PHRASE;

    static {
        for(var concept:CONCEPTS) for(var alias:concept) GLOSSARY.put(alias,concept);
        PHRASE=Pattern.compile(GLOSSARY.keySet().stream()
            .sorted(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()))
            .map(alias->alias.charAt(0)<'a'||alias.charAt(0)>'z' ? Pattern.quote(alias)
                : "(?<![\\p{IsLatin}\\p{N}])"+Pattern.quote(alias)+"(?![\\p{IsLatin}\\p{N}])")
            .collect(Collectors.joining("|")));
    }

    private SearchExpansion() {}

    record Alternative(String query,List<String> terms) {}

    static List<Alternative> alternatives(String query,List<String> original,List<String> additional) {
        if(original.isEmpty()) return List.of();
        var candidates=new ArrayList<>(additional);
        candidates.addAll(glossaryRewrites(query));
        return selectAlternatives(original,candidates,false);
    }

    private static List<String> glossaryRewrites(String query) {
        String normalized=normalize(query);
        var matcher=PHRASE.matcher(normalized);
        if(!matcher.find()) return List.of();

        // Keep a bounded set of rewrites and carry non-glossary terms into every one.
        List<String> rewrites=List.of("");
        int end=0;
        do {
            String alias=matcher.group();
            String prefix=normalized.substring(end,matcher.start());
            var next=new ArrayList<String>();
            for(String rewrite:rewrites) {
                for(String replacement:GLOSSARY.get(alias)) {
                    next.add(rewrite+prefix+" "+replacement+" ");
                }
            }
            rewrites=next.stream().distinct().limit(MAX_ALTERNATIVES+1).toList();
            end=matcher.end();
        } while(matcher.find());

        String suffix=normalized.substring(end);
        return rewrites.stream().map(rewrite->SEPARATORS.matcher(rewrite+suffix).replaceAll(" ").strip()).toList();
    }

    static List<Alternative> selectAlternatives(List<String> original,List<String> candidates) {
        return selectAlternatives(original,candidates,true);
    }

    private static List<Alternative> selectAlternatives(List<String> original,List<String> candidates,boolean external) {
        var seen=new HashSet<Set<String>>();
        seen.add(Set.copyOf(original));
        var result=new ArrayList<Alternative>();
        for(String candidate:candidates) {
            String variant=candidate.strip();
            if(external&&!validVariant(variant)) continue;
            var terms=SearchTerms.queryTerms(variant);
            if(!terms.isEmpty()&&terms.size()<=SearchTerms.MAX_QUERY_TERMS&&seen.add(Set.copyOf(terms))) {
                result.add(new Alternative(variant,terms));
                if(result.size()==MAX_ALTERNATIVES) break;
            }
        }
        return List.copyOf(result);
    }

    static boolean validVariant(String text) {
        return !text.isBlank()&&text.length()<=MAX_VARIANT_LENGTH&&text.codePoints().noneMatch(Character::isISOControl);
    }

    static List<String> suggestions(String query) {
        return switch(normalize(query)) {
            case "smell detection","异味检测" -> List.of("气味检测","代码异味检测");
            default -> List.of();
        };
    }

    private static String normalize(String query) {
        return SEPARATORS.matcher(Normalizer.normalize(query,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)).replaceAll(" ").strip();
    }
}
