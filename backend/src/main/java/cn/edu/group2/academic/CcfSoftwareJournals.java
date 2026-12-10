package cn.edu.group2.academic;

import java.util.*;

/** Software engineering, systems software and languages section of the public CCF directory. */
final class CcfSoftwareJournals {
    static final String SOURCE="https://www.ccf.org.cn/Academic_Evaluation/TCSE_SS_PDL/";
    private static final Map<String,List<String>> JOURNALS=Map.of(
        "A",normalize(
            "ACM Transactions on Programming Languages and Systems",
            "ACM Transactions on Software Engineering and Methodology",
            "IEEE Transactions on Software Engineering", "IEEE Transactions on Services Computing"),
        "B",normalize(
            "Automated Software Engineering", "Empirical Software Engineering", "IET Software",
            "Information and Software Technology", "Journal of Functional Programming",
            "Journal of Software: Evolution and Process", "Journal of Systems and Software", "Requirements Engineering",
            "Science of Computer Programming", "Software and Systems Modeling", "Software Testing, Verification and Reliability",
            "Software: Practice and Experience"),
        "C",normalize(
            "Computer Languages, Systems and Structures", "International Journal of Software Engineering and Knowledge Engineering",
            "International Journal of Software Tools for Technology Transfer", "Journal of Logical and Algebraic Methods in Programming",
            "Journal of Web Engineering", "Service Oriented Computing and Applications", "Software Quality Journal",
            "Theory and Practice of Logic Programming", "Proceedings of the ACM on Programming Languages"));

    private static List<String> normalize(String... values) {return Arrays.stream(values).map(AdvancedSearchIndex::key).toList();}
    static List<String> venues(String tier) {return JOURNALS.getOrDefault(tier,List.of());}
    static String tier(String venue) {
        String key=AdvancedSearchIndex.key(venue);
        return JOURNALS.entrySet().stream().filter(entry->entry.getValue().contains(key)).map(Map.Entry::getKey).findFirst().orElse("");
    }
    private CcfSoftwareJournals() {}
}
