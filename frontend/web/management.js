import {node, uiText, literal, paging, button, field, form, facts, disclosure, controls, link, params, identifier as id} from './ui.js';
import {listView, open, post, json, stateName, reasonField} from './admin-list.js';
import {mountGovernance, mountAuthorization} from './admin-governance.js';
import {mountInstitutions, mountMatches} from './admin-directory.js';
import {deskIcon} from './personal.js';
import {adminLayout,adminLink} from './admin-navigation.js';
import {mountFeedback} from './feedback.js';
import {mountCrawl} from './crawl.js';

export function mountAdmin(host,view,subview='') {
  const [route,filter,offset,claim]=subview.split('/');
  const {panel,header,key,page}=adminLayout(host,route);
  if(view.status.isConnected) panel.before(view.status);
  if (key==='overview') return overview(panel,header,view);
  if (key==='reviews') return view.review(panel,filter,offset,claim);
  const renderers={
    users:accounts,
    works:mountGovernance,
    institutions:mountInstitutions,
    matches:mountMatches,
    authorization:mountAuthorization,
    statistics,
    imports:history,
    feedback:()=>mountFeedback(panel,{...view,adminQueue:{filter,offset,id:claim}}),
    crawl:()=>page==='alerts'?indexAlerts(panel,view):mountCrawl(panel,{request:view.api,signal:view.signal})
  };
  const message=node('div',null,'admin-response');
  message.setAttribute('role','status');
  panel.before(message);
  async function load(){
    panel.replaceChildren();
    message.replaceChildren(node('span','正在读取数据…'));
    try {
      await renderers[key](panel,view,page);
      if (!view.signal.aborted) message.replaceChildren();
    } catch (error) {
      if (!view.signal.aborted) failure(message,error,load);
    }
  }
  return load();
}

function failure(target,error,retry,section) {
  const note=node('div',null,'admin-error');
  const text=node('div');
  if(section) text.append(node('strong',section));
  text.append(node('span',error.status===503||error.name==='TimeoutError'
    ?'暂时无法读取这部分数据，其他功能仍可使用。':error.message));
  note.append(text,button('重试',retry));
  target.replaceChildren(note);
}

const formatCount=n=>Number.isFinite(n) ? n.toLocaleString('en-US') : '—';

function shortcuts(){
  const box=node('section',null,'console-box quick-box');
  const links=node('div',null,'quick-grid');
  for (const [key,title,hint,icon] of [
    ['users','查找用户','账号、角色与认证状态','profile'],
    ['works','管理成果','修订题录、撤稿与恢复','reading'],
    ['crawl','采集数据','新建任务与定时计划','crawl'],
    ['institution-new','登记机构','录入名称、地区和官网','library'],
    ['rankings','导入期刊分区','发布 JCR 或中科院名录','statistics'],
    ['audit','查看操作日志','追溯管理员的操作记录','searches']
  ]){
    const item=adminLink(key,title,icon);
    item.append(node('small',hint),deskIcon('next'));
    links.append(item);
  }
  box.append(node('h3','常用操作'),links);
  return box;
}

function overview(host,header,view) {
  // Routes stay usable even while counts are loading or a single API is unavailable.
  const tasks=node('div',null,'task-grid');
  const counters=[];
  for (const [key,label,icon] of [
    ['reviews','待审核申请','outcomes'],['feedback','待处理反馈','feedback'],
    ['conflicts','题录冲突','reading'],['matches','署名待复核','nodes']
  ]){
    const item=adminLink(key,label,icon);
    const count=node('strong','—');
    counters.push(count);
    item.append(count,deskIcon('next'));
    tasks.append(item);
  }
  const stamp=node('small',null,'console-stamp');
  const notice=node('div',null,'admin-response');
  const lists=node('div',null,'admin-lists');
  const numbers=node('section',null,'console-box');
  const info=node('div',null,'admin-summary');
  const trend=node('div');
  const columns=node('div',null,'console-insights');
  notice.setAttribute('role','status');
  numbers.setAttribute('aria-live','polite');
  info.append(numbers,trend);
  columns.append(lists,info);
  host.append(tasks,notice,shortcuts(),columns);

  function part(path,target,section,render){
    let running;
    return function load(){
      if(running) return running;
      target.replaceChildren(node('span','正在读取数据…','admin-note'));
      running=(async()=>{
        try {
          const data=await view.api(path,{signal:AbortSignal.timeout(25000)});
          if(view.signal.aborted) return;
          target.replaceChildren();
          render(data);
        } catch(error) {
          if(!view.signal.aborted) failure(target,error,load,section);
        } finally { running=null; }
      })();
      return running;
    };
  }
  const loadTasks=part('/api/admin/dashboard',notice,'待办统计',data=>{
    const sum=data.claims.reduce((n,row)=>n+row.pending,0);
    [sum,data.feedbackPending,data.openConflicts,data.matchOpen].forEach((n,i)=>counters[i].textContent=formatCount(n));
    stamp.replaceChildren(node('span','待办更新于'),literal(new Date(data.generatedAt).toLocaleTimeString('en-GB',{hour12:false})));
    lists.replaceChildren(claimsTable(data),attention(data));
    trend.replaceChildren(registrations(data));
  });
  const loadNumbers=part('/api/admin/statistics',numbers,'平台数据',stats=>{
    const title=node('div',null,'console-subhead');
    title.append(node('h3','平台数据'),literal('R'+(stats.catalogRevision??'—')));
    numbers.append(title);
    for(const [label,value] of [
      ['累计注册',stats.users],['科研人员',stats.researchers],
      ['真实成果',stats.realCatalogTotal],['演示成果',stats.demoCatalogTotal]
    ]){
      const row=node('div',null,'summary-total');
      row.append(node('span',label),node('strong',formatCount(value)));
      numbers.append(row);
    }
  });
  const refresh=button('刷新数据',reload);
  refresh.prepend(deskIcon('refresh'));
  header.append(stamp,refresh);
  async function reload(){
    refresh.disabled=true;
    try { await Promise.allSettled([loadTasks(),loadNumbers()]); }
    finally {refresh.disabled=false;}
  }
  return reload();
}

function attention(data){
  const box=node('section',null,'console-box');
  box.append(node('h3','需要关注'));
  for(const [label,value,key] of [
    ['审核领取已过期',data.expiredClaimLeases,'reviews/:EXPIRED'],
    ['反馈领取已过期',data.expiredFeedbackLeases,'feedback/EXPIRED'],
    ['补采异常',data.indexAttention,'alerts']
  ]){
    const a=adminLink(key,label);
    a.append(node('strong',formatCount(value)),deskIcon('next'));
    box.append(a);
  }
  return box;
}

function indexAlerts(host,view) {
  const states={TASK_MISSING:'尚未创建任务',FAILED:'采集失败',STOPPED:'已停止',RETRYING:'正在重试',REVIEW_REQUIRED:'有冲突待复核',PARTIAL:'仅采集部分数据'};
  return listView(host,view,'/api/admin/dashboard/index-attention',{
    empty:'暂无需要跟进的补采任务。',
    rowLabel:row=>row.targetLabel||row.id,
    show(out,row) {
      out.append(node('p',states[row.attention]||row.attention),
        adminLink('reviews/INDEX:APPROVED/0/'+encodeURIComponent(row.id),'打开申请详情','next'));
    }
  })();
}

function claimsTable(dashboard) {
  const rows = node('table',null,'review-table');
  const heading = rows.createTHead().insertRow();
  for (const name of ['申请类型','待审核','处理中','待补充']) {
    const label = node('th',name);
    label.scope = 'col';
    heading.append(label);
  }
  const body = rows.createTBody();
  const labels = {IDENTITY:'身份认证',PORTAL:'认领门户',PORTAL_NEW:'新建门户',OUTCOME:'认领贡献',REVOKE:'撤销贡献',INDEX:'补采',INSTITUTION:'机构登记',SUPPLEMENT:'成果补录',CORRECTION:'题录纠错'};
  for (const row of dashboard.claims) {
    const line = body.insertRow();
    const label = node('th',labels[row.kind] || row.kind);
    label.scope = 'row';
    line.append(label);
    for (const [count,state] of [[row.pending,'PENDING_REVIEW'],[row.reviewing,'UNDER_REVIEW'],[row.needsInfo,'NEED_MORE_INFO']]) {
      const cell=node('td');
      if (count) {
        const action=node('a',formatCount(count));
        action.href='#admin/reviews/'+row.kind+':'+state;
        cell.append(action);
      } else cell.textContent='0';
      line.append(cell);
    }
  }
  const title = node('h3','各类申请待办');
  title.id = 'queue-heading';
  rows.setAttribute('aria-labelledby',title.id);
  const work=node('section',null,'console-box');
  const top=node('div',null,'console-subhead');
  top.append(title,adminLink('reviews/:ALL','全部申请','next'));
  work.append(top,rows);
  return work;
}

function registrations(dashboard) {
  const section=node('section',null,'console-box');
  const head=node('div',null,'console-subhead');
  head.append(node('h3','近七日注册'),node('small','北京时间'));
  const bars=node('ol',null,'registration-chart');
  const counts=dashboard.registrations || [];
  const max=Math.max(1,...counts);
  const date=new Intl.DateTimeFormat('en-US',{month:'numeric',day:'numeric',timeZone:'Asia/Shanghai'});
  counts.forEach((count,i)=>{
    const item=node('li');
    const bar=node('span');
    bar.style.height=(count/max*100)+'%';
    const track=node('div');
    track.append(bar);
    item.append(node('strong',formatCount(count)),track,node('small',date.format(dashboard.generatedAt-(6-i)*86400000)));
    bars.append(item);
  });
  section.append(head,bars);
  return section;
}

async function accounts(host,view) {
  const roles={USER:'普通用户',RESEARCHER:'科研人员',ADMIN:'管理员'};
  const term=field('用户名或显示名称','q',{type:'search',maxLength:100});
  const role=field('账号角色','role',{options:{'':'全部角色',...roles}});
  const result=node('section',null,'account-results');
  let filters={},generation=0;
  const search=form([term,role],'查询用户',async values=>{
    filters=Object.fromEntries(values);
    await load(0);
  },view.status);
  search.classList.add('account-filters');
  search.append(button('重置',()=>{search.reset();filters={};open(view,()=>load(0))();}));
  host.append(search,adminLink('reviews/IDENTITY:PENDING_REVIEW','审核身份认证申请','next'),result);
  async function load(page) {
    const ticket=++generation;
    const data=await view.api('/api/admin/dashboard/users?'+params({...filters,page,size:20}));
    if (view.signal.aborted || ticket!==generation) return;
    const list=node('ul',null,'console-users');
    for (const row of data.items) {
      const item=node('li');
      const name=node('div');
      name.append(literal(row.displayName),literal('@'+row.username));
      const identity=node('div');
      identity.append(node('span',roles[row.role] || '—'),node('small',row.orcidVerified?'ORCID 已验证':'ORCID 未验证'));
      const detail=node('div');
      const joined=node('small');
      joined.append(node('span','注册日期'),' ',literal(new Date(row.createdAt).toLocaleDateString('sv-SE')));
      detail.append(node('span',row.linked?'已关联学者门户':'未关联学者门户'),joined);
      item.append(name,identity,detail);
      list.append(item);
    }
    result.replaceChildren(list);
    if (!data.items.length) result.append(node('p','没有符合条件的用户。'));
    if (data.total || page) result.append(paging(data,next=>open(view,()=>load(next))()));
  }
  await load(0);
}

const auditLabels={
  "IMPORT_PUBLISHED": "发布导入批次",
  "CLAIM_TRANSITION": "变更申请状态",
  "PROFILE_UPDATE": "更新个人资料",
  "CRAWL_SOURCE_CONFIG": "配置采集来源",
  "CRAWL_SOURCE_PAUSED": "暂停采集来源",
  "METADATA_LOCKED": "锁定题录",
  "METADATA_REVISED": "发布题录修订",
  "METADATA_UNLOCKED": "解除题录锁定",
  "WORK_LIFECYCLE": "变更成果状态",
  "WORK_MERGED": "合并成果",
  "INSTITUTION_REGISTER": "登记机构",
  "INSTITUTION_MERGE": "合并机构",
  "INSTITUTION_EDIT": "编辑机构资料",
  "INSTITUTION_STATE": "变更机构状态",
  "SCHOLAR_FIELDS_PUBLISHED": "发布研究领域",
  "SCHOLAR_REGISTERED": "登记学者",
  "JOURNAL_RANKING_PUBLISHED": "发布期刊分区",
  "FIELD_TAXONOMY_REPLACED": "发布分类树",
  "CATALOG_DERIVED_RECLAIM": "回收过期索引",
  "RESEARCH_STEWARD": "更新机构审核权限",
  "RESEARCH_UNIT": "调整机构层级",
  "MATCH_CREATED": "创建署名复核",
  "MATCH_REFRESHED": "刷新署名复核",
  "UNBIND_PORTAL": "解除门户绑定",
  "OUTCOME_ANNOTATION_UPDATED": "更新成果说明",
  "FEEDBACK_TAKE": "领取反馈",
  "FEEDBACK_RELEASE": "释放反馈",
  "FEEDBACK_NEED_MORE_INFO": "要求补充反馈材料",
  "FEEDBACK_RESOLVE": "完成反馈处理",
  "FEEDBACK_REJECT": "驳回反馈",
  "CONFLICT_KEEP": "保留当前公开记录",
  "CONFLICT_REJECT": "驳回提案",
  "CONFLICT_ADOPT": "采纳来源提案",
  "MATCH_KEEP": "保留未匹配",
  "MATCH_ADOPT": "采纳署名匹配",
  "MATCH_REJECT": "驳回候选",
  "REVOKE_PORTAL": "撤销门户管理权限",
  "REVOKE_OUTCOME": "解除成果关联",
  "INDEX_MATERIAL_UPDATED": "更新补采材料",
  "PORTAL_MATERIAL_UPDATED": "更新门户材料",
  "INSTITUTION_MATERIAL_UPDATED": "更新机构材料",
  "SUPPLEMENT_MATERIAL_UPDATED": "更新补录材料",
  "CORRECTION_MATERIAL_UPDATED": "更新纠错材料"
};
const actionName=action=>auditLabels[action]||action;

function history(host,view,page) {
  if(page==='rankings') return host.append(rankingImport(view));
  if(page==='audit') return listView(host,view,'/api/admin/audit',{
    rowLabel:row=>[new Date(row.createdAt).toLocaleString('sv-SE'),row.actorName,uiText(actionName(row.action))].filter(Boolean).join(' · '),
    show(out,row){
      out.append(node('h3','操作详情'),facts([['操作人',row.actorName],['操作类型',actionName(row.action)],['变更前',stateName(row.beforeState)],['变更后',stateName(row.afterState)],
        ['记录编号',row.objectId],['操作时间',new Date(row.createdAt).toLocaleString('sv-SE')],['操作依据',row.reason]]),
        disclosure('查看完整记录',json(row)));
    }
  })();
  return listView(host,view,'/api/admin/imports',{
    rowLabel:row=>[row.sourceName||'导入',new Date(row.createdAt).toLocaleString('sv-SE')].join(' · '),
    show(out,row){
      out.append(node('h3','导入批次'),facts([['批次编号',row.id],['来源',row.sourceName],['状态',stateName(row.state)],
        ['收到记录',row.received],['新增',row.inserted],['更新',row.updated],['未变',row.unchanged],['重复',row.duplicates],['冲突',row.conflicts],
        ['导入时间',new Date(row.createdAt).toLocaleString('sv-SE')]]),disclosure('查看完整记录',json(row)));
    }
  })();
}

function rankingImport(view) {
  const box = node('section');
  const file = field('期刊分区名录（JSON）','edition',{type:'file',required:true});
  file.querySelector('input').accept = '.json,application/json';
  const permission = field('已核对并获准在本平台公开展示该名录','authorized',{type:'checkbox',required:true});
  file.addEventListener('change', () => { permission.querySelector('input').checked = false; });
  box.append(node('p','选择完整名录。文件须包含 scheme（JCR 或 CAS）、editionYear、sourceName、sourceUrl 和 entries。每条记录须有 venue、subject、tier。'),
    node('p','成功发布后，新目录使用该体系的整份新名录。其他体系和旧快照保持原样。'),
    form([file,permission],'核对并发布名录',async (values,operation) => {
      const selected = values.get('edition');
      if (!selected?.size || selected.size > 12 * 1024 * 1024) throw Error('请提供非空的 JSON 文件，最大 12 MB。');
      let edition;
      try { edition = JSON.parse(await selected.text()); }
      catch { throw Error('文件不是有效的 UTF-8 JSON，请检查后重新选择。'); }
      const {scheme,editionYear,sourceName,sourceUrl,entries} = edition || {};
      if (!['JCR','CAS'].includes(scheme) || !Number.isInteger(editionYear) || editionYear < 1900 || editionYear > 2200 ||
          ![sourceName,sourceUrl].every(v => typeof v === 'string' && v.trim()) ||
          !Array.isArray(entries) || !entries.length || entries.length > 50000 || edition.withdraw) {
        throw Error('名录体系、年份、来源或条目数不正确。请提供 1 至 50,000 条完整记录。');
      }
      const tierPattern = scheme === 'JCR' ? /^Q[1-4]$/ : /^[1-4]$/;
      const clean = entries.map((row,i) => {
        const {venue,subject,tier} = row || {};
        if (![venue,subject,tier].every(v => typeof v === 'string' && v.trim()) || !tierPattern.test(tier))
          throw Error('第 ' + (i+1) + ' 条的期刊、学科或分区不正确，请检查后重新选择。');
        return {venue,subject,tier};
      });
      const {currentRevision} = await view.api('/api/admin/catalog-retention');
      if (view.signal.aborted || !operation.isConnected || selected !== operation.elements.edition.files[0] ||
          !operation.elements.authorized.checked) return;
      const title = scheme === 'JCR' ? 'JCR' : '中科院';
      const description = editionYear + ' 年 ' + title + ' 分区，共 ' + clean.length + ' 条';
      const notice = document.documentElement.lang === 'en'
        ? 'Replace the entire ' + scheme + ' list at R' + currentRevision + '?\n' +
          editionYear + ' ' + scheme + ' rankings (' + clean.length + ' entries)\n' +
          sourceName + '\n' + sourceUrl + '\nPublish to the public catalog?'
        : '将在 R' + currentRevision + ' 的基础上整表替换' + title + '分区名录。\n' +
          description + '\n' + sourceName + '\n' + sourceUrl + '\n确认公开发布？';
      if (!window.confirm(notice)) return;
      const result = await view.api('/api/admin/journal-rankings/' + scheme,{method:'PUT',
        body:{baseRevision:currentRevision,editionYear,sourceName,sourceUrl,publishAuthorized:true,entries:clean}});
      operation.reset();
      view.status.textContent = '已发布到 R' + result.revision + '，' + description + '。';
    },view.status));
  box.prepend(node('h3','发布已授权的期刊分区名录'));
  return box;
}

function taskCatalog(task) {
  const {filters, dataset, targetRevision:revision} = task;
  const criteria = filters.criteria || {};
  return './?' + params({
    q:filters.q, from:filters.from, to:filters.to, revision,dataset,
    type:criteria.types, scholar:criteria.scholars, institution:criteria.institutions, field:criteria.fields,
    author:criteria.author,sourceInstitution:criteria.sourceInstitution,jcr:criteria.jcr,cas:criteria.cas,
    venue:criteria.venues,publisher:criteria.publishers,oa:criteria.oa,includeDescendants:criteria.includeDescendants,
    institutionScope:criteria.institutionScope,topic:criteria.topic,booleanQuery:criteria.booleanQuery,
    openFulltext:criteria.openFulltext,ccfTier:criteria.ccfTier,variant:criteria.variants,
    excludeRetracted:filters.excludeRetracted || null,...criteria.attributes
  });
}

function showSnapshot(task,title) {
  if (!task?.result) return null;
  const snapshot = node('div');
  const catalogLink=link('打开同版同条件成果',taskCatalog(task));
  catalogLink.target='_blank';catalogLink.rel='noopener';
  snapshot.append(facts([
    ['目录版本',task.targetRevision],['成果总数',task.result.metrics?.total],['论文',task.result.metrics?.papers],
    ['已知引用论文',task.result.metrics?.citationKnown],['开放获取论文',task.result.metrics?.openPapers]
  ]),task.releaseAvailable===false?node('p','目录版本已过期，仍可查看统计快照。'):catalogLink,disclosure('详细统计和计算口径',json(task.result)));
  return disclosure(title,snapshot);
}

async function statistics(host,view,page) {
  const tasks = node('section');
  const retention = node('section');
  if(page==='retention'){host.append(retention);return renderRetention();}
  const endpoint = '/api/admin/statistics/tasks';
  const load = listView(tasks,view,endpoint,{
    rowLabel:row => (row.dataset === 'demo' ? '演示数据' : '真实数据') + ' · R' + row.targetRevision + ' · ' + row.id,
    async show(out,row,reload) {
      const path = endpoint + '/' + id(row.id);
      const task = await view.api(path);
      out.append(facts([['任务编号',task.id],['目录版本',task.targetRevision],['状态',stateName(task.state)],['错误',task.errorMessage],
        ['目录版本现状',task.releaseAvailable ? task.stale ? '历史快照' : '当前目录' : '已过期']]),
      disclosure('固定筛选条件',json(task.filters)));
      for (const result of [showSnapshot(task,'本次统计快照'),showSnapshot(task.previousSuccess,'上次成功的统计快照')]) {
        if (result) out.append(result);
      }
      if (task.releaseAvailable && task.state === 'FAILED') out.append(button('重试失败任务',open(view,async () => {
        const next = await post(view,path + '/retry');
        out.replaceChildren(node('p','已提交重试 · ' + next.id));
        await reload();
      })));
    }
  });
  const subset = [
    field('数据目录','dataset',{options:{real:'真实数据',demo:'演示数据'}}),field('关键词','q'),
    field('起始年','from',{type:'number'}),field('终止年','to',{type:'number'}),
    field('机构编号','institution'),field('领域','field'),field('固定目录版本','revision',{type:'number'}),
    field('成果类型','type',{options:{'':'全部',PAPER:'论文',PATENT:'授权专利',PROJECT:'项目',AWARD:'获奖'}}),
    field('布尔表达式','booleanQuery')
  ];
  const operation=form(subset,'提交统计更新',async values=>{
    if(values.get('from')&&values.get('to')&&Number(values.get('from'))>Number(values.get('to'))) throw Error('起始年不能晚于终止年。');
    const task = await post(view,endpoint + '?' + params(Object.fromEntries(values)));
    view.status.textContent = '已提交统计任务 ' + task.id + '。';
    await load();
  },view.status);
  const extra=disclosure('更多统计条件',node('div',null,'stats-more'));
  extra.lastElementChild.append(...subset.slice(4,7),subset[8]);
  operation.querySelector('button').before(extra);
  operation.classList.add('stats-form');
  host.append(node('h3','创建统计任务'),operation);
  const previous = sessionStorage.getItem('academic-last-catalog');
  if (previous) host.append(button('沿用最近成功检索提交统计',open(view,async () => {
    const task = await post(view,endpoint + '?' + previous);
    view.status.textContent = '已提交统计任务 ' + task.id + '。';
    await load();
  })));
  host.append(node('h3','任务进度与结果'),tasks);
  await load();
  async function renderRetention() {
    const path = '/api/admin/catalog-retention';
    const policy = await view.api(path);
    if (view.signal.aborted) return;
    retention.replaceChildren(facts([
      ['当前目录版本',policy.currentRevision],['最早可查版本',policy.minimumAvailableRevision],
      ['可回收早于此版本的索引',policy.eligibleBeforeRevision],['保留时长（小时）',policy.retentionHours]
    ]));
    if(policy.eligibleBeforeRevision<=policy.minimumAvailableRevision) {
      retention.append(node('p','暂无需要回收的过期索引。','queue-empty'));
      return;
    }
    retention.append(form([field('回收理由','reason',reasonField),field('确认回收过期检索索引','confirm',{type:'checkbox',required:true})],
      '回收过期索引',async values => {
        const result = await post(view,path + '/reclaim',{reason:values.get('reason')});
        await renderRetention();
        retention.append(node('h3','本次回收计数'),facts([['检索词',result.deleted.search_term],['检索文档',result.deleted.search_document],
          ['索引字段',result.deleted.work_search_value],['索引记录',result.deleted.work_search_projection]]));
        view.status.textContent = '已记录索引回收。';
      },view.status));
  }
}
