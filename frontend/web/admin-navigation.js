import {node,uiText} from './ui.js';
import {deskIcon} from './personal.js';

// One index for the rail, page titles, section links and task search.
const groups=[
  ['审核与反馈',[
    ['reviews','申请审核','outcomes','审核身份认证、门户认领、成果补录、题录纠错和补采申请。','科研人员 登记 撤销 贡献 通过 驳回 补充材料'],
    ['feedback','用户反馈','feedback','受理用户报告的错误、重复记录和失效链接。','公众 处理 举报'],
    ['matches','署名匹配','nodes','核对论文上的作者和机构，决定是否关联到已有记录。','学者 消歧 复核 同名',[
      ['matches','待复核与历史','裁决 驳回 采纳'],['sources','查找署名并创建复核','来源 候选 人物 机构']
    ]],
    ['relations','成果关联审核','badge','核验项目、论文、专利、数据和代码之间的关联。','项目 关系 资源']
  ]],
  ['用户与机构',[
    ['users','用户目录','profile','按用户名、显示名称或角色查询账号，查看认证和门户绑定状态。','账号 人员 ORCID 注册'],
    ['authorization','授权与解绑','lock','查看用户的学者门户和成果授权，按核验依据撤销绑定。','权限 授权治理 取消'],
    ['institutions','机构与学科','library','管理机构资料、重复机构和学者研究领域。','学校 单位',[
      ['institutions','机构目录','启用 停用 修订 历史 层级 审核权限'],['institution-new','登记机构','新增 创建'],['institution-merge','合并机构','归并 去重'],
      ['fields','学者研究领域','登记'],['taxonomy','学科分类树','发布 领域']
    ]]
  ]],
  ['成果与数据',[
    ['works','成果管理','reading','查找成果、修订题录、变更状态或合并重复记录。','论文 专利 项目 获奖 治理',[
      ['works','成果列表','修订 撤稿 删除 恢复 失效 锁定 题名'],['conflicts','题录冲突','裁决 采纳 来源'],
      ['merge','合并成果','归并 去重'],['changes','按编号修订','历史 版本 锁定'],['quality','数据质量','检查 来源 统计']
    ]],
    ['crawl','数据采集','crawl','按来源创建采集任务、配置定时计划，查看任务进度。','来源 论文 全文 OpenAlex DOI 调度',[
      ['crawl','采集任务与计划','新建 启停 额度'],['alerts','补采异常','失败 重试 提醒']
    ]],
    ['imports','导入与审计','searches','查询数据导入批次、发布期刊分区或追溯管理员操作。','',[
      ['imports','导入记录','批次'],['rankings','导入期刊分区','JCR CAS 中科院 名录 发布'],['audit','操作日志','管理审计 历史']
    ]],
    ['statistics','统计与版本','statistics','更新统计快照，检查历史版本和索引保留范围。','数据报表',[
      ['statistics','统计任务','快照 更新 重试'],['retention','目录版本与索引','回收 过期 保留']
    ]],
    ['monitor','运行监控','quota','检查服务状态、积压任务和审核进度。','性能 健康']
  ]]
];
const instructions={
  "matches": "按复核状态查找提案，核对原始署名后决定采纳、保留或驳回。",
  "sources": "按成果编号和署名顺序浏览，或输入成果编号直接查找。选择人物或机构署名后，查询候选并提交复核。",
  "institutions": "按名称、别名或编号查找机构，打开记录可编辑资料、查看历史或变更使用状态。",
  "institution-new": "先在机构目录核对重名记录，再填写正式名称、官网和独立证据。",
  "institution-merge": "只合并同一机构的重复记录。先选择要合并的机构和要保留的机构，再预览影响。",
  "fields": "查找学者，读取已登记的研究领域。发布后会替换该学者的领域列表。",
  "taxonomy": "读取当前或历史分类，编辑上下级关系。发布会替换整棵分类树。",
  "works": "打开一条成果可修订题录、锁定资料、标记撤稿或恢复记录。",
  "conflicts": "比较当前公开题录与来源提案，核对差异和证据后再裁决。",
  "merge": "合并同一成果的重复记录。先预览两条题录和关联影响，再确认保留哪一条。",
  "changes": "输入成果编号即可查看修订历史、变更锁定状态或直接发布题录修订。",
  "quality": "检查成果分类、机构匹配和来源覆盖情况，选择待裁决冲突进入处理列表。",
  "crawl": "选择数据来源并创建任务。可查看账户额度、设置定时采集或跟踪任务进度。",
  "alerts": "查看失败、停止或只采集了部分数据的补采任务，打开原申请跟进。",
  "imports": "打开导入批次，查看新增、更新、重复及冲突记录的数量。",
  "rankings": "选择获授权的 JCR 或中科院名录文件，核对年份和条目数量后再发布。",
  "audit": "按时间倒序查看管理员操作。打开记录可核对操作对象和处理依据。",
  "statistics": "按数据范围创建统计任务，或在任务列表中查看进度、结果和重试选项。",
  "retention": "核对可查版本和保留期限。回收仅清理过期检索索引，保留历史资料。"
};
const home=['overview','管理首页','workspace','查看待办事项，或直接选择要办理的业务。','总览 工作台'];
const entries=[home,...groups.flatMap(([,items])=>items)];
const destinations={relations:'relations.html?view=desk&state=PENDING&back=admin',monitor:'relations.html?view=monitor&back=admin'};
export function adminLink(key,label,icon) {
  const a=node('a',null,'console-link');
  a.href=Object.hasOwn(destinations,key)?destinations[key]:key==='overview'?'#admin':'#admin/'+key;
  if(Object.hasOwn(destinations,key)&&new URLSearchParams(location.search).get('dataset')==='demo') a.href+='&dataset=demo';
  if(icon) a.append(deskIcon(icon));
  a.append(node('span',label));
  if(Object.hasOwn(destinations,key)) a.append(deskIcon('arrow'));
  return a;
}

function navigation(active){
  const rail=node('aside',null,'admin-rail');
  const toggle=node('button',null,'admin-toggle secondary-button');
  toggle.type='button';
  toggle.setAttribute('aria-controls','admin-menu');
  toggle.setAttribute('aria-expanded','false');
  toggle.append(deskIcon('workspace'),node('span','全部管理功能'),deskIcon('next'));
  const menu=node('div');menu.id='admin-menu';
  const search=node('label',null,'admin-search');
  const input=node('input');
  input.type='search';
  input.placeholder='搜索后台功能';
  input.setAttribute('aria-label',input.placeholder);
  input.autocomplete='off';
  search.append(deskIcon('search'),input);
  const nav=node('nav',null,'admin-switch');
  nav.setAttribute('aria-label','管理功能');
  function item([key,title,icon]) {
    const a=adminLink(key,title,icon);
    if (active[0]===key) a.setAttribute('aria-current','page');
    return a;
  }
  nav.append(item(home));
  for(const [label,items] of groups) nav.append(node('p',label),...items.map(item));
  const results=node('div',null,'admin-results');
  results.hidden=true;
  results.setAttribute('aria-live','polite');
  function filter(){
    const term=input.value.trim().toLowerCase();
    results.replaceChildren();
    nav.hidden=!!term;
    results.hidden=!term;
    if(!term) return;
    const matches=(...words)=>words.some(t=>t&&(t+' '+uiText(t)).toLowerCase().includes(term));
    for(const [key,label,icon,desc,aliases,tabs] of entries){
      const hits=tabs?.filter(([,name,keywords])=>matches(name,keywords)) || [];
      if (matches(label,aliases)||(!hits.length&&matches(desc))) results.append(adminLink(key,label,icon));
      for (const [tab,name] of hits) {
        if (tab===key&&matches(label,aliases)) continue;
        const a=adminLink(tab,name,icon);
        a.append(node('small',label));
        results.append(a);
      }
    }
    if(!results.childElementCount) results.append(node('p','没找到功能，请换个关键词。'));
  }
  input.oninput=filter;
  input.onkeydown=e=>{
    if(e.key==='Enter'&&!e.isComposing) { e.preventDefault(); results.querySelector('a')?.click(); }
    if(e.key==='Escape'&&input.value) { e.preventDefault();input.value='';filter(); }
  };
  function show(expanded){
    toggle.setAttribute('aria-expanded',String(expanded));
    rail.classList.toggle('expanded',expanded);
  }
  toggle.onclick=()=>show(!rail.classList.contains('expanded'));
  rail.onkeydown=e=>{
    if(e.key==='Escape'&&!e.defaultPrevented&&rail.classList.contains('expanded')) { show(false);toggle.focus(); }
  };
  menu.onclick=e=>{
    if(e.target.closest('a')) { input.value='';filter();show(false); }
  };
  menu.append(search,nav,results);
  rail.append(toggle,menu);
  return rail;
}

export function adminLayout(host,route) {
  const active=entries.find(([key,,,,,tabs])=>!Object.hasOwn(destinations,key)&&(key===route||tabs?.some(([tab])=>tab===route))) || home;
  const [key,label,,description,,tabs]=active;
  const current=tabs?.find(([tab])=>tab===route);
  const main=node('div',null,'console-content');
  const header=node('div',null,'console-heading');
  if(active!==home) {
    const path=node('nav',null,'admin-path');
    path.setAttribute('aria-label','当前位置');
    path.append(adminLink('overview',home[1]),deskIcon('next'));
    if(current && current[0]!==key) path.append(adminLink(key,label),deskIcon('next'));
    path.append(node('span',current?.[1] || label));
    main.append(path);
  }
  const title=node('h2',current?.[1]||label);
  title.tabIndex=-1;
  header.append(title);
  main.append(header,node('p',instructions[current?.[0]]||description,'admin-intro'));
  if(tabs){
    const sections=node('nav',null,'admin-tabs');
    sections.setAttribute('aria-label',label);
    for(const [tab,name] of tabs) {
      const a=adminLink(tab,name);
      if(tab===route) a.setAttribute('aria-current','page');
      sections.append(a);
    }
    main.append(sections);
  }
  const panel=node('div',null,'admin-panel');
  panel.dataset.page=current?.[0]||key;
  main.append(panel);
  host.classList.add('admin-tools');
  host.append(navigation(active),main);
  host.addEventListener('click',event=>{
    const link=event.target.closest('a');
    if(!link||event.ctrlKey||event.metaKey||event.shiftKey||link.href!==location.href) return;
    const back=[...panel.querySelectorAll('.queue-detail:not([hidden]) > button')].at(-1);
    if(back){event.preventDefault();back.click();}
    else { title.focus({preventScroll:true});window.scrollTo(0,0); }
  });
  window.setPageTitle?.(current?.[1]||label);
  return {panel,header,key,page:current?.[0]||key};
}
