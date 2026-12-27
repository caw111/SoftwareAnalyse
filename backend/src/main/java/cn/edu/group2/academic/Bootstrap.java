package cn.edu.group2.academic;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class Bootstrap implements ApplicationRunner {
    final Db db;final AuthService auth;final ImportService imports;
    private final InstitutionDirectoryService directory;
    @Value("${app.demo}") boolean demo;
    @Value("${app.initialize-institutions:true}") boolean initializeInstitutions;
    @Value("${app.admin-password}") String adminPassword;
    @Value("${app.demo-count}") int demoCount;
    Bootstrap(Db db,AuthService auth,ImportService imports,InstitutionDirectoryService directory) {
        this.db=db;this.auth=auth;this.imports=imports;this.directory=directory;
    }
    @Override @Transactional
    public void run(ApplicationArguments args) {
        db.one("SELECT revision FROM catalog_release WHERE id=1 FOR UPDATE");
        boolean firstStart=db.count("SELECT COUNT(*) FROM app_user")==0;
        if(firstStart) {
            if(!demo&&adminPassword.length()<16) throw new IllegalStateException("Production first start requires ADMIN_PASSWORD with at least 16 characters");
            auth.createUser("admin",demo?"DemoPass2026!":adminPassword,"平台管理员","ADMIN");
        }
        if(!demo) {
            if(initializeInstitutions && db.count("SELECT COUNT(*) FROM institution")==0) registerInstitutions();
            return;
        }
        if(!firstStart) return;
        String admin=db.one("SELECT id FROM app_user WHERE username='admin'").get("id").toString();
        auth.createUser("researcher","DemoPass2026!","林知远 · 演示科研人员","RESEARCHER");
        auth.createUser("reader","DemoPass2026!","访客研究员 · 演示普通用户","USER");
        String[] institutions={"示例大学 · 计算机学院","示例科技大学","示例研究院","示例大学 · 信息学院"};
        for(int i=0;i<institutions.length;i++) db.update("INSERT INTO institution VALUES(?,?)","I"+(i+1),institutions[i]);
        String[] names={"林知远","林知远","陈思宁","周予安","李文澜","王清和","赵亦舟","刘星遥","孙嘉禾","吴明川","郑时雨","许予墨"};
        for(int i=0;i<names.length;i++) db.update("INSERT INTO scholar VALUES(?,?,?,?,TRUE)","S"+(i+1),names[i],"I"+(i%4+1),"课程演示人物，独立标识 S"+(i+1)+"；同名不代表同一人。姓名、机构与成果均为模拟资料。");
        var actor=new AuthService.Actor(admin,"admin","平台管理员","ADMIN");
        int count=Math.max(0,Math.min(demoCount,100000));
        for(int offset=0;offset<count;offset+=200) {
            List<ImportService.WorkInput> works=new ArrayList<>();
            for(int i=offset;i<Math.min(offset+200,count);i++) works.add(sample(i,names));
            imports.ingest(new ImportService.Batch("bootstrap-"+offset,"课程模拟数据 v1",works),actor);
        }
    }
    // The release lock above serializes startup with manual registration. Use the same
    // validation, audit trail and versioned records as an administrator registration.
    private void registerInstitutions() {
        var admins=db.rows("SELECT id,display_name FROM app_user WHERE username='admin' AND role='ADMIN' AND closed_at IS NULL");
        if(admins.isEmpty()) return;
        var admin=admins.getFirst();
        var actor=new AuthService.Actor(admin.get("id").toString(),"admin",admin.get("displayName").toString(),"ADMIN");
        record Entry(String code,String name,String english,String website,String evidence) {}
        var entries=List.of(
            new Entry("CAS","中国科学院","Chinese Academy of Sciences","https://www.cas.cn/","https://english.cas.cn/about-cas/profile/"),
            new Entry("THU","清华大学","Tsinghua University","https://www.tsinghua.edu.cn/","https://www.tsinghua.edu.cn/en/"),
            new Entry("UCAS","中国科学院大学","University of Chinese Academy of Sciences","https://www.ucas.ac.cn/","https://english.ucas.ac.cn/"),
            new Entry("ZJU","浙江大学","Zhejiang University","https://www.zju.edu.cn/","https://www.zju.edu.cn/english/"),
            new Entry("SJTU","上海交通大学","Shanghai Jiao Tong University","https://www.sjtu.edu.cn/","https://en.sjtu.edu.cn/"),
            new Entry("PKU","北京大学","Peking University","https://www.pku.edu.cn/","https://english.pku.edu.cn/"),
            new Entry("BUAA","北京航空航天大学","Beihang University","https://www.buaa.edu.cn/","https://ev.buaa.edu.cn/"),
            new Entry("HIT","哈尔滨工业大学","Harbin Institute of Technology","https://www.hit.edu.cn/","https://en.hit.edu.cn/"),
            new Entry("USTC","中国科学技术大学","University of Science and Technology of China","https://www.ustc.edu.cn/","https://en.ustc.edu.cn/"),
            new Entry("BUPT","北京邮电大学","Beijing University of Posts and Telecommunications","https://www.bupt.edu.cn/","https://xwb.bupt.edu.cn/info/1069/2714.htm")
        );
        String reason="系统自动初始化空机构目录，依据机构官网核对中英文名称，未变更人员归属或认证权限。";
        for(var entry:entries) {
            var details=new InstitutionService.Details(entry.name(),entry.english(),"中国",entry.website(),"","",reason);
            directory.register(new InstitutionDirectoryService.Register("bootstrap-institution-v1-"+entry.code(),
                "INST-"+entry.code(),details,reason,entry.evidence(),false),actor);
        }
    }
    static ImportService.WorkInput sample(int i,String[] names) {
        String type=switch(i%8) {case 5->"PATENT";case 6->"PROJECT";case 7->"AWARD";default->"PAPER";};
        String role=switch(type) {case "PAPER"->"AUTHOR";case "PATENT"->"INVENTOR";case "PROJECT"->"PI";default->"AWARDEE";};
        String[] themes={"知识图谱","分布式系统","机器学习","数据治理","软件工程","并发控制","可信计算","学术网络"};
        String[] titles={"面向学术发现的知识表示与推理","低延迟服务中的一致性与并发优化","多模态学习的可解释性研究","科研数据的溯源与质量评估","软件架构演化及质量度量","高并发事务的冲突检测方法","隐私保护下的可信数据协同","跨机构协作网络分析"};
        List<ImportService.Contributor> people=new ArrayList<>();
        if(!type.equals("AWARD")||i%16!=7) {
            for(int s:new int[]{i%names.length,(i+1)%names.length}) people.add(new ImportService.Contributor("S"+(s+1),names[s],role,"I"+(s%4+1)));
        }
        String identifierType=switch(type) {case "PATENT"->"application_number";case "PROJECT"->"approval_number";case "AWARD"->"award_project_number";default->null;};
        String notice="模拟记录，不作为真实科研评价依据";
        Map<String,Object> details=switch(type) {
            case "PATENT" -> Map.of("grantEvidence","模拟授权公告，仅用于课程测试","jurisdiction","DEMO");
            case "PROJECT" -> Map.of("notice",notice,"projectCategory",i/8%2==0?"课程模拟重点项目":"课程模拟青年项目");
            case "AWARD" -> {
                var award=new LinkedHashMap<String,Object>();award.put("notice",notice);
                award.put("awardName",i/16%2==0?"课程模拟科技进步奖":"课程模拟协作奖");award.put("awardLevel",i/8%2==0?"模拟一等奖":"模拟二等奖");
                award.put("recipientType",i%16==7?"ORGANIZATION":"PERSON");
                if(i%16==7) award.put("completionUnitsRaw",List.of("示例大学 · 信息学院"));
                yield award;
            }
            default -> Map.of("notice",notice);
        };
        return new ImportService.WorkInput(type,titles[i%titles.length]+" · "+String.format("%05d",i+1),i%19==0?null:String.valueOf(2019+i%8),type.equals("PAPER")?"10.99999/demo."+(i+1):null,type.equals("PAPER")?null:"000"+(i+1),identifierType,type.equals("PAPER")?null:"DEMO",
            "本记录用于演示"+themes[i%8]+"领域的检索、统计和来源追踪。所有人物、题录、编号及评价数值均为人工构造；不是外部来源的真实科研成果。",
            type.equals("PAPER")?"示例计算研究学报":"课程模拟公告",type.equals("PAPER")&&i%3!=0?i%80:null,type.equals("PAPER")?"DemoCitation":null,i%3==0?"UNKNOWN":(i%3==1?"OPEN":"NOT_FOUND"),true,
            "demo-"+(i+1),"https://example.org/academic/demo/"+(i+1),people,List.of("I"+(i%4+1)),List.of(themes[i%8]),details);
    }
}
