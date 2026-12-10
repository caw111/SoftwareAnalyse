import {node, link, button, field, controls, facts, paging, form, params, publicRequest, identifier as id} from './ui.js';
import {mountNetwork} from './network.js';
import {mountFeedback} from './feedback.js';

const body = document.querySelector('#directory-body');
const status = document.querySelector('#directory-status');
const title = document.querySelector('#directory-title');
const nav = document.querySelector('#directory-nav');
let activeRequest;

const modes = {scholars:'学者目录', institutions:'机构目录', network:'共著网络', resolve:'DOI 解析', feedback:'数据反馈'};
const datasets = {real:'真实数据', demo:'演示数据'};
const labels = {PAPER:'论文', PATENT:'授权专利', PROJECT:'科研项目', AWARD:'获奖成果'};

function href(values) { return 'directory.html?' + params(values); }

function go(values, replace = false) {
  history[replace ? 'replaceState' : 'pushState'](null, '', href(values));
  render();
}

function detailUrl(item, scope) {
  return './?' + params({work:item.id, dataset:scope.dataset, revision:scope.revision});
}

function cards(parent, rows, describe) {
  const stack = node('div', null, 'migration-stack');
  for (const row of rows) {
    const card = node('article');
    card.append(...describe(row));
    stack.append(card);
  }
  parent.append(rows.length ? stack : node('p', '当前范围没有记录。'));
}

function filterForm(state, mode) {
  const items = [field('名称或编号', 'q', {value:state.q, maxLength:120})];
  if (mode === 'scholars') items.push(
    field('数据目录', 'dataset', {value:state.dataset, options:datasets}),
    field('当前机构编号', 'institution', {value:state.institution}),
    field('研究领域', 'field', {value:state.field}),
    field('领域范围', 'fieldScope', {value:state.fieldScope, options:{profile:'学者登记领域', outcomes:'署名成果领域'}}),
    field('包含下级领域', 'includeDescendants', {type:'checkbox', value:state.includeDescendants !== 'false'}));
  else items.push(field('机构状态', 'state', {value:state.state, options:{'':'全部状态',ACTIVE:'使用中',DISABLED:'已停用'}}));
  return form(items, '查找', (values, filter) => {
    const selection = Object.fromEntries(values);
    if (mode === 'scholars') selection.includeDescendants = String(filter.elements.includeDescendants.checked);
    go({view:mode, ...selection});
  }, status);
}

async function directory(state, api, signal) {
  const {view, q, dataset, revision, institution, field:domain, fieldScope, includeDescendants, state:orgState, page = 0} = state;
  body.append(filterForm(state, view));
  const result = await api('/api/' + view + '?' + params(view === 'institutions'
    ? {q, state:orgState, revision, page, size:20}
    : {q, dataset, revision, institution, field:domain, fieldScope, includeDescendants, page, size:20}));
  if (signal.aborted) return;
  const fixed = {...state, revision:result.revision};
  const directoryMode = view === 'institutions' ? 'institution' : 'scholar';
  cards(body, result.items, row => [
    node('h3', row.name), node('p', [row.id, row.institutionName, row.state].filter(Boolean).join(' · ')),
    link('查看' + (view === 'institutions' ? '机构资料' : '学者门户'), href({view:directoryMode, id:row.id, dataset, revision:result.revision}))
  ]);
  if (result.notes) body.append(node('p', result.notes));
  body.append(paging(result, next => go({...fixed, page:next})));
}

function distribution(heading, items, format) {
  const rows = node('ul');
  for (const entry of items || []) rows.append(node('li', format(entry)));
  return rows.children.length ? [node('h3', heading), rows] : [];
}

async function scholar(state, api, signal) {
  const {id:scholarId, revision, dataset, section = 'confirmed', page = 0} = state;
  const suffix = '/api/scholars/' + id(scholarId);
  const result = await api(suffix + '/portal?' + params({revision,dataset,section,page,size:20}));
  if (signal.aborted) return;
  const person = result.scholar;
  const fixed = {...state, revision:result.works.revision};
  title.textContent = person.name;
  body.append(facts([
    ['学者编号', person.id], ['机构', person.institutionName],
    ['ORCID', person.orcid], ['简介', person.bio], ['目录版本', fixed.revision]
  ]));
  body.append(controls(
    button('已确认成果（' + result.statistics.metrics.total + '）', () => go({...fixed, section:'confirmed', page:0})),
    button('来源候选（' + result.candidateTotal + '）', () => go({...fixed, section:'candidates', page:0})),
    link('查看合作', href({view:'network', dataset, revision:fixed.revision, scholar:person.id})),
    link('申请认领此门户', 'account.html?' + params({kind:'PORTAL',work:person.id,dataset})),
    link('反馈学者资料', href({view:'feedback', kind:'PORTAL', id:person.id}))
  ));
  body.append(node('h2', section === 'confirmed' ? '已确认成果' : '来源署名候选'));
  cards(body, result.works.items, item => [
    link(item.title, detailUrl(item, fixed)), node('p', [labels[item.type], item.venue, item.dateValue || item.year].filter(Boolean).join(' · '))
  ]);
  body.append(paging(result.works, next => go({...fixed, page:next})));
  const stats = result.statistics;
  body.append(node('h2', '确认成果统计'),
    ...distribution('成果类型', stats.types, row => (labels[row.type] || row.type) + ' · ' + row.count),
    ...distribution('成果年份', stats.years, row => (row.year ?? '年份未知') + ' · ' + row.count),
    ...distribution('引用覆盖', stats.citations, row => row.source + ' · 覆盖 ' + row.covered + ' 篇'),
    node('p', result.notes));
  try {
    const domains = await api(suffix + '/fields?' + params({revision:fixed.revision}));
    if (!signal.aborted) body.prepend(facts([['登记研究领域', domains.fields], ['登记来源', domains.sourceName]]));
  } catch (error) {
    if (!signal.aborted) status.textContent = '研究领域资料暂时无法读取。' + error.message;
  }
}

async function org(state, api, signal) {
  const result = await api('/api/institutions/' + id(state.id) + '?' + params({revision:state.revision}));
  if (signal.aborted) return;
  title.textContent = result.name;
  body.append(facts([
    ['机构编号', result.id], ['请求编号', result.requestedId], ['状态', result.state], ['英文名称', result.englishName],
    ['国家或地区', result.country], ['官网', result.website], ['ROR', result.rorId], ['目录版本', result.catalogRevision]
  ]), controls(
    link('查找当前学者', href({view:'scholars', institution:result.id, revision:result.catalogRevision})),
    link('查找历史署名成果', './?' + params({institution:result.id, revision:result.catalogRevision}))
  ));
  if (Array.isArray(result.aliases)) body.append(...distribution('历史名称与别名', result.aliases, row => row.aliasText || row.alias || row.name || row));
}

function resolve(state, api) {
  const result = node('div', null, 'migration-stack');
  body.append(form([
    field('DOI 或 DOI 链接', 'doi', {value:state.doi, required:true, maxLength:300}),
    field('数据目录', 'dataset', {value:state.dataset, options:datasets})
  ], '解析 DOI', async values => {
    const data = await api('/api/papers/resolve?' + params({...Object.fromEntries(values), revision:state.revision}));
    result.replaceChildren(node('h2', data.doi));
    const publisher = new URL(data.publisherUrl);
    if (['https:', 'http:'].includes(publisher.protocol)) {
      const external = link('在出版方网站打开', publisher.href);
      external.rel = 'noopener noreferrer';
      result.append(external);
    }
    if (data.local) result.append(link('查看库内详情', detailUrl(data.local, data)));
    else result.append(node('p','当前目录没有收录该 DOI。'));
  }, status), result);
}

async function render() {
  activeRequest?.abort();
  activeRequest = new AbortController();
  const {signal} = activeRequest;
  const state = {view:'scholars', ...Object.fromEntries(new URL(location.href).searchParams)};
  state.dataset = state.dataset === 'demo' ? 'demo' : 'real';
  const api = (path, options) => publicRequest(path, {...options, signal});
  const section = {scholar:'scholars', institution:'institutions'}[state.view] || state.view;
  nav.replaceChildren(...Object.entries(modes).map(([view, label]) => {
    const item = link(label, href({view, dataset:state.dataset}));
    if (view === section) item.setAttribute('aria-current','page');
    return item;
  }));
  title.textContent = modes[section] || modes.scholars;
  status.textContent = '';
  body.replaceChildren();
  try {
    if (state.view === 'scholar') await scholar(state, api, signal);
    else if (state.view === 'institution') await org(state, api, signal);
    else if (state.view === 'network') mountNetwork(body, {state, api, status, signal, detailUrl});
    else if (state.view === 'resolve') resolve(state, api);
    else if (state.view === 'feedback') {
      body.append(link('使用账号提交反馈','account.html?' + params({kind:'FEEDBACK',target:state.kind,work:state.id})));
      await mountFeedback(body, {api, status, signal, state});
    }
    else await directory({...state, view:state.view === 'institutions' ? 'institutions' : 'scholars'}, api, signal);
  } catch (error) {
    if (signal.aborted) return;
    status.textContent = error.message;
    if (error.status === 410) body.append(button('使用最新目录', () => go({...state, page:0, revision:null})));
  }
}

window.addEventListener('popstate', render);
render();
