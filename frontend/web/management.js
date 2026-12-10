import {node, button, field, form, facts, disclosure, controls, link, params, identifier as id} from './ui.js';
import {listView, open, post, json, reasonField} from './admin-list.js';
import {mountGovernance, mountAuthorization} from './admin-governance.js';
import {mountInstitutions, mountMatches} from './admin-directory.js';

export function mountAdmin(host, view, navigateClaim) {
  host.classList.add('migration-tools');
  const area = node('div');
  const tabs = [
    ['总览与待办', panel => overview(panel,view,navigateClaim)],
    ['成果治理', panel => mountGovernance(panel,view)],
    ['机构与学科', panel => mountInstitutions(panel,view)],
    ['人物与机构消歧', panel => mountMatches(panel,view)],
    ['授权治理', panel => mountAuthorization(panel,view)],
    ['统计任务与版本', panel => statistics(panel,view)],
    ['导入与审计', panel => history(panel,view)]
  ];
  function select(index) {
    const panel = node('section',null,'migration-stack');
    area.replaceChildren(panel);
    for (const [position,button] of buttons.entries()) button.setAttribute('aria-pressed',String(index === position));
    open(view,() => tabs[index][1](panel))();
  }
  const buttons = tabs.map(([title],index) => button(title,() => select(index)));
  host.append(controls(...buttons),area);
  select(0);
}

async function overview(host, view, navigateClaim) {
  const [dashboard,stats] = await Promise.all([view.api('/api/admin/dashboard'),view.api('/api/admin/statistics')]);
  if (view.signal.aborted) return;
  host.append(facts([
    ['目录版本',stats.catalogRevision],['真实成果',stats.realCatalogTotal],['演示成果',stats.demoCatalogTotal],
    ['用户',stats.users],['科研人员',stats.researchers],['反馈待处理',dashboard.feedbackPending],
    ['题录冲突',dashboard.openConflicts],['消歧待复核',dashboard.matchOpen],['补采提醒',dashboard.indexAttention]
  ]));
  const rows = node('ul');
  const labels = {IDENTITY:'身份认证',PORTAL:'认领门户',PORTAL_NEW:'新建门户',OUTCOME:'认领贡献',REVOKE:'撤销贡献',INDEX:'补采',INSTITUTION:'机构登记',SUPPLEMENT:'成果补录',CORRECTION:'题录纠错'};
  for (const row of dashboard.claims) rows.append(node('li',(labels[row.kind] || row.kind) + ' · 待审核 ' + row.pending + ' · 处理中 ' + row.reviewing + ' · 待补充 ' + row.needsInfo));
  const attention = node('section');
  host.append(node('h3','各类申请待办'),rows,node('p',dashboard.notes),node('h3','补采异常任务'),attention);
  const load = listView(attention,view,'/api/admin/dashboard/index-attention',{
    rowLabel:row => row.targetLabel || row.id,
    show(out,row) { out.append(node('p',row.attention + (row.errorCode ? ' · ' + row.errorCode : '')),button('打开申请详情',() => navigateClaim(row.id))); }
  });
  await load();
}

function history(host,view) {
  const imports = node('section'), audit = node('section');
  host.append(node('h3','导入批次'),imports,node('h3','管理审计'),audit);
  const loadImports = listView(imports,view,'/api/admin/imports',{rowLabel:row => (row.sourceName || '导入') + ' · ' + row.id});
  const loadAudit = listView(audit,view,'/api/admin/audit',{rowLabel:row => [row.action,row.actorName,row.objectId].filter(Boolean).join(' · ')});
  return Promise.all([loadImports(),loadAudit()]);
}

function taskCatalog(task) {
  const {filters, dataset, targetRevision:revision} = task;
  const criteria = filters.criteria || {};
  return './?' + params({
    q:filters.q, from:filters.from, to:filters.to, revision,dataset,
    type:criteria.types, scholar:criteria.scholars, institution:criteria.institutions, field:criteria.fields,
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
