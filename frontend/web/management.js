import {node, literal, paging, button, field, form, facts, disclosure, controls, link, params, identifier as id} from './ui.js';
import {listView, open, post, json, reasonField} from './admin-list.js';
import {mountGovernance, mountAuthorization} from './admin-governance.js';
import {mountInstitutions, mountMatches} from './admin-directory.js';

import {deskIcon} from './personal.js';

function shortcut(title,href,icon) {
  const a=node('a',null,'console-link');
  a.href=href;
  a.append(deskIcon(icon),node('span',title));
  return a;
}

export function mountAdmin(host,view,navigateClaim,subview) {
  host.classList.add('migration-tools','admin-tools');
  const tabs=[
    ['overview','总览与待办','workspace',panel=>overview(panel,view,navigateClaim)],
    ['users','用户目录','profile',panel=>accounts(panel,view)],
    ['works','成果治理','reading',panel=>mountGovernance(panel,view,subview==='conflicts')],
    ['institutions','机构与学科','library',panel=>mountInstitutions(panel,view)],
    ['matches','人物与机构消歧','nodes',panel=>mountMatches(panel,view)],
    ['authorization','授权治理','admin',panel=>mountAuthorization(panel,view)],
    ['statistics','统计任务与版本','statistics',panel=>statistics(panel,view)],
    ['imports','导入与审计','searches',panel=>history(panel,view)]
  ];
  const active=tabs.find(([key])=>key===(subview==='conflicts'?'works':subview)) || tabs[0];
  const nav=node('nav',null,'admin-switch');
  nav.setAttribute('aria-label','治理功能');
  nav.append(node('p','平台管理'));
  for (const tab of tabs) {
    const [key,label,icon]=tab;
    const item=button(label,()=>{ location.hash=key==='overview'?'admin':'admin/'+key; });
    item.prepend(deskIcon(icon));
    if (tab===active) item.setAttribute('aria-current','page');
    nav.append(item);
  }
  nav.append(node('p','日常处理'),shortcut('申请审核','#workspace','outcomes'),
    shortcut('公众反馈审核','#feedback','feedback'),shortcut('来源采集','#crawl','crawl'),
    shortcut('运行监控','relations.html?view=monitor','quota'));
  const main=node('div',null,'console-content');
  const header=node('div',null,'console-heading');
  const title=node('h2',active[1]);
  const back=shortcut('返回工作台','#workspace','back');
  header.append(title,back);
  main.append(header);
  host.append(nav,main);
  window.setPageTitle?.(active[1]);
  const panel=node('section',null,'migration-stack');
  main.append(panel);
  const reload=button('刷新数据',load);
  async function load(){
    reload.disabled=true;
    panel.replaceChildren(node('p','正在读取数据…','admin-note'));
    try {
      view.status.textContent='';
      const body=node('div',null,'migration-stack');
      await active[3](body);
      if (!view.signal.aborted) panel.replaceChildren(body);
    } catch (error) {
      if (!view.signal.aborted) {panel.replaceChildren();view.status.textContent=error.message;}
    } finally { reload.disabled=false; }
  }
  reload.prepend(deskIcon('refresh'));
  if (active[0]==='overview') header.insertBefore(reload,back);
  return load();
}

const formatCount=n=>Number.isFinite(n) ? n.toLocaleString('en-US') : '—';
function metric(label,value,caption,extra,href,icon) {
  const item=shortcut(label,href,icon);
  item.classList.add('console-metric');
  const note=node('small');
  note.append(node('span',caption),literal(formatCount(extra)));
  item.append(node('strong',formatCount(value)),note);
  return item;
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

async function overview(host,view,navigateClaim) {
  const [dashboard,stats]=await Promise.all([view.api('/api/admin/dashboard'),view.api('/api/admin/statistics')]);
  if (view.signal.aborted) return;
  const metrics=node('div',null,'console-metrics');
  const sum=key=>dashboard.claims.reduce((total,row)=>total+row[key],0);
  metrics.append(
    metric('累计注册',stats.users,'科研人员',stats.researchers,'#admin/users','profile'),
    metric('真实成果',stats.realCatalogTotal,'演示成果',stats.demoCatalogTotal,'#admin/works','reading'),
    metric('待审核申请',sum('pending'),'处理中',sum('reviewing'),'#workspace','outcomes'),
    metric('反馈待处理',dashboard.feedbackPending,'领取已过期',dashboard.expiredFeedbackLeases,'#feedback','feedback')
  );
  const info=node('div',null,'console-insights');
  const queue=node('section',null,'console-box');
  queue.append(node('h3','需要关注'));
  for(const [label,value,href,icon] of [
    ['题录冲突',dashboard.openConflicts,'#admin/conflicts','reading'],
    ['消歧待复核',dashboard.matchOpen,'#admin/matches','nodes'],
    ['审核领取已过期',dashboard.expiredClaimLeases,'#workspace/:UNDER_REVIEW','outcomes'],
    ['补采提醒',dashboard.indexAttention,'#crawl','crawl']
  ]) {
    const item=shortcut(label,href,icon);
    item.append(node('strong',formatCount(value)),deskIcon('next'));
    queue.append(item);
  }
  info.append(registrations(dashboard),queue);
  const stamp=node('div',null,'console-stamp');
  stamp.append(node('span','目录版本'),literal('R'+(stats.catalogRevision??'—')),node('span','更新时间'),
    literal(dashboard.generatedAt ? new Date(dashboard.generatedAt).toLocaleString('sv-SE',{hour12:false}):'—'));
  host.append(stamp,metrics,info);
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
        action.href='#workspace/'+row.kind+':'+state;
        cell.append(action);
      } else cell.textContent='0';
      line.append(cell);
    }
  }
  const attention = node('section');
  const title = node('h3','各类申请待办');
  title.id = 'queue-heading';
  rows.setAttribute('aria-labelledby',title.id);
  const work=node('section',null,'console-box');
  const top=node('div',null,'console-subhead');
  top.append(title,shortcut('全部申请','#workspace/:ALL','next'));
  work.append(top,rows,node('p',dashboard.notes,'admin-note'));
  attention.className='console-box';
  attention.append(node('h3','补采异常任务'));
  host.append(work,attention);
  const load = listView(attention,view,'/api/admin/dashboard/index-attention',{
    rowLabel:row => row.targetLabel || row.id,
    show(out,row) { out.append(node('p',row.attention + (row.errorCode ? ' · ' + row.errorCode : '')),button('打开申请详情',() => navigateClaim(row.id))); }
  });
  await load();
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
  host.append(search,node('p','仅显示未注销账号。身份认证申请请前往申请审核。','admin-note'),result);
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

function history(host,view) {
  const imports = node('section'), audit = node('section');
  host.append(rankingImport(view),node('h3','导入批次'),imports,node('h3','管理审计'),audit);
  const loadImports = listView(imports,view,'/api/admin/imports',{rowLabel:row => (row.sourceName || '导入') + ' · ' + row.id});
  const loadAudit = listView(audit,view,'/api/admin/audit',{rowLabel:row => [row.action,row.actorName,row.objectId].filter(Boolean).join(' · ')});
  return Promise.all([loadImports(),loadAudit()]);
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
  return disclosure('发布已授权的期刊分区名录',box);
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
  snapshot.append(facts([
    ['目录版本',task.targetRevision],['成果总数',task.result.metrics?.total],['论文',task.result.metrics?.papers],
    ['已知引用论文',task.result.metrics?.citationKnown],['开放获取论文',task.result.metrics?.openPapers]
  ]),link('打开同版同条件成果',taskCatalog(task)),disclosure('详细统计和计算口径',json(task.result)));
  return disclosure(title,snapshot);
}

async function statistics(host,view) {
  const tasks = node('section');
  const retention = node('section');
  const endpoint = '/api/admin/statistics/tasks';
  const load = listView(tasks,view,endpoint,{
    rowLabel:row => (row.dataset === 'demo' ? '演示数据' : '真实数据') + ' · R' + row.targetRevision + ' · ' + row.id,
    async show(out,row,reload) {
      const path = endpoint + '/' + id(row.id);
      const task = await view.api(path);
      out.append(facts([['任务编号',task.id],['目录版本',task.targetRevision],['状态',task.state],['错误',task.errorMessage],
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
  host.append(node('h3','统计快照任务'),form(subset,'提交统计更新',async values => {
    const task = await post(view,endpoint + '?' + params(Object.fromEntries(values)));
    view.status.textContent = '已提交统计任务 ' + task.id + '。';
    await load();
  },view.status));
  const previous = sessionStorage.getItem('academic-last-catalog');
  if (previous) host.append(button('沿用最近成功检索提交统计',open(view,async () => {
    const task = await post(view,endpoint + '?' + previous);
    view.status.textContent = '已提交统计任务 ' + task.id + '。';
    await load();
  })));
  host.append(tasks,node('h3','目录保留与回收'),retention);
  await Promise.all([load(),renderRetention()]);
  async function renderRetention() {
    const path = '/api/admin/catalog-retention';
    const policy = await view.api(path);
    if (view.signal.aborted) return;
    retention.replaceChildren(facts([
      ['当前目录版本',policy.currentRevision],['最早可查版本',policy.minimumAvailableRevision],
      ['可回收早于此版本的索引',policy.eligibleBeforeRevision],['保留时长（小时）',policy.retentionHours]
    ]),form([field('回收理由','reason',reasonField),field('确认回收过期检索索引','confirm',{type:'checkbox',required:true})],
      '回收过期索引',async values => {
        const result = await post(view,path + '/reclaim',{reason:values.get('reason')});
        await renderRetention();
        retention.append(disclosure('本次回收计数',json(result.deleted)));
        view.status.textContent = '已记录索引回收。';
      },view.status));
  }
}
