package cn.edu.group2.academic;

import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CollaborationService implements ResearchBlockPolicy {
    private final Db db;
    private final PublicRecords records;
    private final WorkspaceEvents events;
    private final ApplicationEventPublisher publisher;
    CollaborationService(Db db,PublicRecords records,WorkspaceEvents events,ApplicationEventPublisher publisher) {
        this.publisher=publisher;
        this.db=db;this.records=records;this.events=events;
    }
    @Override public boolean blocked(String a,String b) {
        return db.count("""
            SELECT COUNT(*) FROM interaction_block WHERE
            (owner_id=? AND target_id=?) OR (owner_id=? AND target_id=?)
            """,a,b,b,a)>0;
    }
    @Override public void canInteract(String user) {
        if (db.count("""
            SELECT COUNT(*) FROM moderation_case c JOIN forum_post p ON p.id=c.post_id
            WHERE p.author_id=? AND c.state IN ('RESTRICT','APPEAL','UPHELD')
            AND EXISTS (SELECT 1 FROM moderation_log l WHERE l.case_id=c.id AND l.decision='RESTRICT')
            """,user)>0) throw new ApiException(403,"LIMITED","互动权限受限，可在处理记录中申诉");
    }
    String lookup(String handle) {
        return (String)db.one("SELECT id FROM app_user WHERE username=? AND closed_at IS NULL",handle.strip().toLowerCase(Locale.ROOT)).get("id");
    }
    String role(String team,String user) {
        var rows=db.rows("SELECT access_role FROM team_member WHERE team_id=? AND user_id=? AND state='ACTIVE'",team,user);
        return rows.isEmpty()?"":(String)rows.getFirst().get("accessRole");
    }
    String require(String team,String user,boolean edit) {
        var role=role(team,user);
        if (role.isEmpty() || edit && role.equals("READER"))throw ApiException.forbidden();
        return role;
    }
    private void enroll(String team,String user,String role,String state) {
        db.update("INSERT INTO team_member(team_id,user_id,access_role,state) VALUES(?,?,?,?)",team,user,role,state);
    }
    private void tell(String user,Map<String,Object> team,long version,String category,String title) {
        String id=team.get("id").toString();
        // Applicants notify the owner, who can open the member list directly.
        String target=category.equals("INVITE") && !user.equals(team.get("ownerId"))?"teamId":"team";
        events.publish(user,category,id,Long.toString(version),title,
            "community.html?dataset="+team.get("dataset")+"&teams=1&"+target+"="+id);
    }
    private void audit(String team,String user,String kind,String body,String work,String assignee,String due) {
        db.update("INSERT INTO team_entry(id,team_id,actor_id,entry_kind,content,work_id,assignee,due_date,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
            Db.id(),team,user,kind,body,work,assignee,due,Db.now());
    }
    @Transactional
    public Object create(String user,String dataset,String name,String summary,boolean visible) {
        canInteract(user);PublicRecords.demo(dataset);
        var id=Db.id();
        db.update("INSERT INTO research_team(id,owner_id,dataset,title,summary,discoverable,created_at) VALUES(?,?,?,?,?,?,?)",
                id,user,dataset,name.strip(),summary,visible,Db.now());
        enroll(id,user,"OWNER","ACTIVE");
        signalTeam(Set.of(user));
        return Map.of("id",id);
    }
    public Object groups(String user,String dataset){
        PublicRecords.demo(dataset);
        return db.rows("""
            SELECT t.id,t.title,t.summary,t.dataset,t.discoverable,t.version,m.state,m.access_role FROM research_team t
            LEFT JOIN team_member m ON t.id=m.team_id AND m.user_id=?
            WHERE t.dataset=? AND (t.discoverable OR m.user_id IS NOT NULL)
            ORDER BY CASE WHEN m.user_id IS NULL THEN 1 ELSE 0 END,t.created_at DESC LIMIT 150
            """,user,dataset);
    }
    private record InviteName(String term,boolean handleOnly) {
        static InviteName parse(String value) {
            String input=Objects.toString(value,"").strip();
            boolean handleOnly=input.startsWith("@") || input.startsWith("＠");
            String term=(handleOnly?input.substring(1):input).strip().toLowerCase(Locale.ROOT);
            return new InviteName(term,handleOnly);
        }
    }

    public Object invitees(String id,String user,String query) {
        if (!"OWNER".equals(role(id,user))) throw ApiException.forbidden();
        canInteract(user);
        var name=InviteName.parse(query);
        String term=name.term();
        if (term.isEmpty()) return Map.of("items",List.of(),"more",false);
        if (term.length()>100) throw ApiException.bad("搜索内容最多 100 个字符");
        String pattern="%"+term.replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        // Return only the two public labels needed to disambiguate matching names.
        var matches=db.rows("""
            SELECT u.username,u.display_name FROM app_user u
            WHERE u.closed_at IS NULL AND u.id<>?
              AND (u.username LIKE ? ESCAPE '!' OR (? AND LOWER(TRIM(u.display_name)) LIKE ? ESCAPE '!'))
              AND NOT EXISTS (SELECT 1 FROM team_member m WHERE m.team_id=? AND m.user_id=u.id)
              AND NOT EXISTS (SELECT 1 FROM interaction_block b WHERE
                  (b.owner_id=? AND b.target_id=u.id) OR (b.owner_id=u.id AND b.target_id=?))
            ORDER BY CASE WHEN u.username=? THEN 0 WHEN LOWER(TRIM(u.display_name))=? THEN 1 ELSE 2 END,u.username
            LIMIT 9
            """,user,pattern,!name.handleOnly(),pattern,id,user,user,term,term);
        return Map.of("items",matches.subList(0,Math.min(matches.size(),8)),"more",matches.size()>8);
    }
    // Older clients submit the typed name. A selection from the picker is always
    // sent as @username so a nickname cannot redirect the invitation.
    private String resolveInvitee(String value) {
        var name=InviteName.parse(value);
        String term=name.term();
        if(term.isBlank())throw ApiException.bad("请输入对方的用户名或昵称");
        var matches=db.rows("""
            SELECT id FROM app_user
            WHERE closed_at IS NULL AND (username=? OR (? AND LOWER(TRIM(display_name))=?))
            LIMIT 2
            """,term,!name.handleOnly(),term);
        if(matches.isEmpty())throw ApiException.bad("找不到该用户。请核对本站用户名或完整昵称，或请对方先注册。");
        if(matches.size()>1)throw ApiException.bad("有多个账号与该名称完全匹配，请从搜索结果中选择或输入 @用户名。");
        return matches.getFirst().get("id").toString();
    }

    public Object invitations(String user) {
        // Pending invitations are independent of notification preferences and the current catalog.
        return db.rows("""
            SELECT t.id,t.title,t.version,t.dataset,m.access_role,u.username AS owner_username,u.display_name AS owner_name,
                   NOT EXISTS (SELECT 1 FROM interaction_block b WHERE
                     (b.owner_id=m.user_id AND b.target_id=u.id) OR (b.owner_id=u.id AND b.target_id=m.user_id)) AS can_accept
            FROM team_member m JOIN research_team t ON t.id=m.team_id JOIN app_user u ON u.id=t.owner_id
            WHERE m.user_id=? AND m.state='INVITED'
            ORDER BY t.created_at DESC,t.id
            """,user);
    }
    @Transactional
    public Map<String,Object> read(String id,String user) {
        var group=db.one("SELECT id,title,summary,dataset,discoverable,version FROM research_team WHERE id=? FOR UPDATE",id);
        var role=require(id,user,false);
        group.put("role",role);
        group.put("members",db.rows("""
            SELECT u.username,u.display_name,m.state,m.access_role FROM team_member m JOIN app_user u ON u.id=m.user_id
            WHERE m.team_id=? AND (m.state='ACTIVE' OR ?='OWNER') ORDER BY u.username
            """,id,role));
        var entries=db.rows("""
            SELECT e.id,e.entry_kind,e.content,e.work_id,e.created_at,e.due_date,e.completed,u.display_name AS actor,a.username AS assignee
            FROM team_entry e JOIN app_user u ON u.id=e.actor_id LEFT JOIN app_user a ON a.id=e.assignee
            WHERE e.team_id=? ORDER BY e.created_at DESC,e.id LIMIT 500
            """,id);
        group.put("entries",entries);
        var works=db.rows("SELECT work_id,section_name FROM team_work WHERE team_id=? ORDER BY added_at,work_id",id);
        var items=records.read((String)group.get("dataset"),works.stream().map(w->(String)w.get("workId")).toList());
        for (var item:items) for(var w:works) if(w.get("workId").equals(item.get("id")))item.put("section",w.get("sectionName"));
        group.put("items",items);
        // Only count live, publicly verifiable contributions in the team's own catalog.
        var confirmed=db.rows("""
            SELECT u.username,w.id,f.field_name
            FROM team_member m JOIN app_user u ON u.id=m.user_id AND u.role='RESEARCHER' AND u.closed_at IS NULL
            JOIN portal_binding p ON p.user_id=m.user_id
            JOIN outcome_binding b ON b.user_id=p.user_id AND b.scholar_id=p.scholar_id
            JOIN work w ON w.id=b.work_id AND w.simulated=? AND w.lifecycle_state='ACTIVE'
            LEFT JOIN work_field f ON f.work_id=w.id
            WHERE m.team_id=? AND m.state='ACTIVE'
            """,PublicRecords.demo((String)group.get("dataset")),id);
        var authors=new TreeMap<String,Set<Object>>();
        var fields=new TreeMap<String,Set<String>>();
        var distinct=new HashSet<Object>();
        for(var row:confirmed){
            String name=(String)row.get("username");
            distinct.add(row.get("id"));
            authors.computeIfAbsent(name,k->new HashSet<>()).add(row.get("id"));
            if(row.get("fieldName") instanceof String area)
                fields.computeIfAbsent(name,k->new TreeSet<>()).add(area);
        }
        group.put("confirmedTotal",distinct.size());
        group.put("research",authors.entrySet().stream().map(a->Map.of("username",a.getKey(),
            "count",a.getValue().size(),"fields",fields.getOrDefault(a.getKey(),Set.of()))).toList());
        return group;
    }
    private void ensureWork(String id,String work) {
        db.one("SELECT work_id FROM team_work WHERE team_id=? AND work_id=?",id,work);
    }
    private static String text(String s) {
        if (s==null || s.isBlank())throw ApiException.bad("请填写内容");
        return s.strip();
    }
    record TeamChanged(Set<String> recipients) {}

    // Take the snapshot before deleting membership rows. Removed users and pending
    // invitees need to invalidate their old view, even after the team disappears.
    private Set<String> teamRecipients(String id,boolean includeApplicants){
        var recipients=new HashSet<String>();
        for(var row:db.rows("SELECT user_id FROM team_member WHERE team_id=? AND (state<>'PENDING' OR ?)",id,includeApplicants))
            recipients.add((String)row.get("userId"));
        return recipients;
    }

    private void signalTeam(Set<String> recipients){
        if(!recipients.isEmpty())publisher.publishEvent(new TeamChanged(Set.copyOf(recipients)));
    }

    @Transactional
    public Object dissolve(String id,String user,long version){
        if(db.rows("SELECT id FROM research_team WHERE id=? AND owner_id=? AND version=? FOR UPDATE",id,user,version).isEmpty())
            throw ApiException.conflict("仅组长可按当前版本解散课题组");
        var recipients=teamRecipients(id,true);
        db.update("DELETE FROM research_team WHERE id=?",id);
        signalTeam(recipients);
        return Map.of("removed",true);
    }

    @Transactional
    public Object change(String id,String user,TeamController.Change c) {
        var teams=db.rows("SELECT * FROM research_team WHERE id=? FOR UPDATE",id);
        if(teams.isEmpty())throw new ApiException(404,"TEAM_NOT_FOUND","课题组不存在或已解散，请返回“我的课题组”重新选择。");
        var team=teams.getFirst();
        var owner=(String)team.get("ownerId");
        String role=role(id,user);
        long version=((Number)team.get("version")).longValue();
        if (role.isEmpty() && !Set.of("ACCEPT","DECLINE","APPLY").contains(c.action())) throw ApiException.forbidden();
        if (!c.action().equals("LEAVE") && !c.action().equals("DECLINE"))canInteract(user);
        if (version!=c.version())throw ApiException.conflict("成员或组库已变更，请刷新后重试");
        var recipients=teamRecipients(id,false);
        switch (c.action()) {
            case "APPLY" -> {
                if (!Boolean.TRUE.equals(team.get("discoverable")) || blocked(user,owner)) throw ApiException.forbidden();
                if (db.count("SELECT COUNT(*) FROM team_member WHERE team_id=? AND user_id=?",id,user)>0)throw ApiException.conflict("已提交申请或已加入");
                recipients.add(user);
                enroll(id,user,"READER","PENDING");
                tell(owner,team,version,"INVITE","有新的课题组申请");
            }
            case "ACCEPT","DECLINE" -> {
                boolean accept=c.action().equals("ACCEPT");
                if (accept && blocked(user,owner))throw ApiException.forbidden();
                int count=db.update(accept?"UPDATE team_member SET state='ACTIVE' WHERE team_id=? AND user_id=? AND state='INVITED'":
                    "DELETE FROM team_member WHERE team_id=? AND user_id=? AND state='INVITED'",id,user);
                if(count!=1)throw ApiException.notFound();
            }
            case "LEAVE" -> {
                if(owner.equals(user))throw ApiException.bad("组长请先转让组长身份");
                db.update("DELETE FROM team_member WHERE team_id=? AND user_id=?",id,user);
            }
            case "INVITE","APPROVE","REMOVE","ROLE","TRANSFER" -> {
                if(!user.equals(owner))throw ApiException.forbidden();
                String target;
                if(c.action().equals("INVITE")) {
                    target=resolveInvitee(c.username());
                    if(target.equals(owner)) throw ApiException.bad("你已是组长，无需邀请自己");
                } else target=lookup(text(c.username()));
                if(target.equals(owner))throw ApiException.bad("不能修改自己的成员角色");
                if(!c.action().equals("REMOVE") && blocked(user,target))throw ApiException.forbidden();
                recipients.add(target);
                var access="EDITOR".equals(c.access())?"EDITOR":"READER";
                switch(c.action()) {
                    case "INVITE" -> {
                        if (db.count("SELECT COUNT(*) FROM team_member WHERE team_id=? AND user_id=?",id,target)>0)throw ApiException.conflict("已在组内或邀请处理中");
                        enroll(id,target,access,"INVITED");tell(target,team,version,"INVITE","收到课题组邀请");
                    }
                    case "REMOVE" -> {
                        if(db.update("DELETE FROM team_member WHERE team_id=? AND user_id=?",id,target)!=1)throw ApiException.notFound();
                    }
                    case "TRANSFER" -> {
                        require(id,target,false);
                        db.update("UPDATE research_team SET owner_id=? WHERE id=?",target,id);
                        db.update("UPDATE team_member SET access_role='EDITOR' WHERE team_id=? AND user_id=?",id,user);
                        db.update("UPDATE team_member SET access_role='OWNER' WHERE team_id=? AND user_id=?",id,target);
                    }
                    default -> {
                        if(db.update("UPDATE team_member SET state='ACTIVE',access_role=? WHERE team_id=? AND user_id=? AND state=?",
                                access,id,target,c.action().equals("APPROVE")?"PENDING":"ACTIVE")!=1)throw ApiException.notFound();
                    }
                }
            }
            case "DONE" -> {
                if(db.update("UPDATE team_entry SET completed=TRUE WHERE team_id=? AND id=? AND assignee=? AND entry_kind='TASK'",id,c.entryId(),user)!=1)
                    throw ApiException.forbidden();
            }
            case "ADD" -> {
                require(id,user,true);
                var items=records.check((String)team.get("dataset"),c.revision(),c.workIds());
                for (var w:items) {
                    if(db.update("UPDATE team_work SET section_name=? WHERE team_id=? AND work_id=?",c.section(),id,w.get("id"))==0)
                        db.update("INSERT INTO team_work(team_id,work_id,section_name,added_at) VALUES(?,?,?,?)",id,w.get("id"),c.section(),Db.now());
                }
                if(db.count("SELECT COUNT(*) FROM team_work WHERE team_id=?",id)>300)throw ApiException.bad("每组最多 300 条成果");
                audit(id,user,"CHANGE","整理了 "+items.size()+" 条成果 · "+c.section(),null,null,null);
            }
            case "NOTE","MEETING","TASK","AGENDA" -> {
                require(id,user,true);
                String target=null;
                if(!c.action().equals("MEETING") && !c.action().equals("AGENDA"))ensureWork(id,c.workId());
                if(c.action().equals("TASK")){
                    target=lookup(text(c.username()));require(id,target,false);
                    if(blocked(user,target))throw ApiException.forbidden();
                    try {java.time.LocalDate.parse(text(c.due()));}catch(java.time.DateTimeException ex){throw ApiException.bad("日期无效");}
                    tell(target,team,version,"TASK","有新的阅读任务");
                }
                audit(id,user,c.action(),text(c.content()),target!=null||c.action().equals("NOTE")?c.workId():null,target,target!=null?c.due():null);
            }
            default -> throw ApiException.bad("不支持此操作");
        }
        db.update("UPDATE research_team SET version=version+1 WHERE id=?",id);
        if (Set.of("ADD","NOTE","MEETING","AGENDA").contains(c.action())) {
            for(var m:db.rows("SELECT user_id FROM team_member WHERE team_id=? AND state='ACTIVE' AND user_id<>? ORDER BY user_id",id,user))
                if(!blocked(user,(String)m.get("userId")))tell((String)m.get("userId"),team,version,"INTERACTION","课题组内容已更新");
        }
        signalTeam(recipients);
        return Map.of("version",version+1);
    }

    @EventListener
    public void closed(WorkspaceEvents.AccountClosed event) {
        var id=event.userId();
        if (db.count("SELECT COUNT(*) FROM research_team WHERE owner_id=?",id)>0)
            throw ApiException.conflict("注销前请先移交或解散本人管理的课题组");
        var recipients=new HashSet<String>();
        for(var row:db.rows("SELECT team_id FROM team_member WHERE user_id=? ORDER BY team_id",id)){
            String team=row.get("teamId").toString();
            db.update("UPDATE research_team SET version=version+1 WHERE id=?",team);
            recipients.addAll(teamRecipients(team,false));
        }
        recipients.remove(id);
        db.update("DELETE FROM team_member WHERE user_id=?",id);
        signalTeam(recipients);
        db.update("DELETE FROM interaction_block WHERE owner_id=? OR target_id=?",id,id);
        db.update("DELETE FROM forum_vote WHERE voter_id=?",id);
        db.update("DELETE FROM research_file WHERE owner_id=?",id);
        db.update("DELETE FROM private_pdf_mark WHERE user_id=?",id);
        db.update("DELETE FROM study_project WHERE user_id=?",id);
        db.update("UPDATE forum_post SET state='DELETED',body='',topic='' WHERE author_id=?",id);
    }
}
