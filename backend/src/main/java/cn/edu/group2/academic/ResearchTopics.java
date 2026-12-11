package cn.edu.group2.academic;

import java.util.List;
import java.util.Map;
import java.util.Set;

final class ResearchTopics {
    private static final Map<String,List<String>> TITLES=Map.of(
        "artificial-intelligence",List.of("artificial intelligence","machine learning","deep learning","large language model","neural network","multimodal learning","人工智能","机器学习","深度学习","大语言模型","神经网络","多模态学习"),
        "software-testing",List.of("software testing","automated testing","test automation","regression testing","mutation testing","unit testing","软件测试","自动化测试","回归测试","变异测试","单元测试","测试用例"),
        "software-architecture",List.of("software architecture","microservice","microservices","software design","design pattern","service oriented architecture","软件架构","微服务","软件设计","设计模式"),
        "cybersecurity",List.of("cybersecurity","information security","intrusion detection","network security","malware detection","privacy preserving","信息安全","网络安全","入侵检测","恶意软件","隐私保护"),
        "data-mining",List.of("data mining","knowledge discovery","knowledge graph","pattern mining","text mining","数据挖掘","知识发现","知识图谱","模式挖掘","文本挖掘"),
        "human-computer-interaction",List.of("human computer interaction","user experience","usability evaluation","interaction design","用户体验","人机交互","可用性评估","交互设计"),
        "distributed-systems",List.of("distributed system","distributed computing","cloud computing","edge computing","consensus protocol","分布式系统","分布式计算","云计算","边缘计算","共识协议"),
        "databases",List.of("database system","database systems","query optimization","transaction processing","database index","database management","relational database","graph database","vector database","数据库系统","关系数据库","图数据库","向量数据库","查询优化","事务处理","并发控制"));

    private static final Map<String,String> LABELS=Map.of(
        "artificial-intelligence","人工智能","software-testing","软件测试","software-architecture","软件架构",
        "cybersecurity","网络与信息安全","data-mining","数据挖掘","human-computer-interaction","人机交互",
        "distributed-systems","分布式系统","databases","数据库","unknown","未识别主题");

    static Set<String> keys() {return TITLES.keySet();}
    static String label(String key) {return LABELS.getOrDefault(key,key);}

    static List<String> titlePhrases(String topic) {
        if(topic.isEmpty()) return List.of();
        var phrases=TITLES.get(topic);
        if(phrases==null) throw ApiException.bad("请选择已支持的研究主题");
        return phrases;
    }
}
