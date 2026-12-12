(() => {
  'use strict';

  const form = document.querySelector('#search-form');
  const summary = document.querySelector('#result-summary');
  const results = document.querySelector('#results');
  const pagination = document.querySelector('#pagination');
  const statistics = document.querySelector('#statistics');
  const detail = document.querySelector('#detail');
  const types = { PAPER: '论文', PATENT: '授权专利', PROJECT: '科研项目', AWARD: '获奖' };
  const roles = { AUTHOR: '作者', INVENTOR: '发明人', PI: '负责人', AWARDEE: '完成人' };
  const dates = { publication_date: '出版时间', grant_date: '授权时间', funding_year: '资助年度', award_year: '奖励年度' };
  const identifiers = {
    application_number: '申请号', approval_number: '批准号', award_project_number: '奖励项目编号',
    department_number: '科学部编号', scientific_department_number: '科学部编号', source_number: '来源编号'
  };
  const pageSizes = ['10', '20', '50', '100'];
  const advanced = document.querySelector('#advanced-search');
  const multiKeys = ['type', 'institution', 'field', 'scholar', 'venue', 'publisher', 'oa'];
  const typeFields = {
    patentInventor:['PATENT','发明人编号'], patentApplicant:['PATENT','申请人'], patentHolder:['PATENT','权利人'],
    patentNumber:['PATENT','专利号'], grantBasis:['PATENT','授权依据'],
    projectLead:['PROJECT','负责人编号'], funder:['PROJECT','资助机构'], projectNumber:['PROJECT','项目号'],
    awardName:['AWARD','奖项名称'], awardAuthority:['AWARD','授奖机构'], awardObject:['AWARD','获奖对象']
  };
  const advancedKeys = [...multiKeys.slice(1), 'excludeRetracted', 'booleanQuery', 'openFulltext', 'ccfTier', 'institutionScope', 'includeDescendants', ...Object.keys(typeFields)];
  const advancedOptions = {
    institutionScope:{'':'人物与机构同一署名',any_contribution:'任一成果署名机构'},
    includeDescendants:{'':'包含下级领域',false:'仅匹配当前领域'}
  };
  const extraNames = ['其他成果类型（PAPER / PATENT / PROJECT / AWARD）','其他机构编号','其他研究领域','其他学者编号','其他发表载体','其他出版商','其他开放状态（OPEN / NOT_FOUND / UNKNOWN）'];
  const extraFields = document.querySelector('#desktop-filters');
  function advancedControl(label, name, control) {
    const field = el('label','',label);
    control.name = name;
    field.append(control);
    extraFields.append(field);
  }
  for (const [key, options] of Object.entries(advancedOptions)) {
    const control = el('select');
    for (const [value, label] of Object.entries(options)) control.add(new Option(label,value));
    advancedControl(key === 'institutionScope' ? '机构匹配口径' : '领域范围', key, control);
  }
  for (const [key, [kind, title]] of Object.entries(typeFields)) {
    const control = el('textarea');
    control.rows = 2;
    advancedControl(title + '（每行一项）',key,control);
    control.parentElement.dataset.typeFilter = kind;
  }
  multiKeys.forEach((key,index) => {
    const control = el('textarea');
    control.rows = 2;
    advancedControl(extraNames[index] + '（每行一项）','extra_' + key,control);
  });
  function updateTypeFilters() {
    for (const field of extraFields.querySelectorAll('[data-type-filter]'))
      field.hidden = field.dataset.typeFilter !== form.elements.type.value || Boolean(form.elements.extra_type.value.trim());
  }
  const splitLines = value => String(value || '').split(/\r?\n/).map(line => line.trim()).filter(Boolean);
  const externalForm = document.querySelector('#external-search-form');
  const expansions = document.querySelector('#external-expansions');
  const externalStatus = document.querySelector('#external-search-status');
  const outsideResults = document.querySelector('#external-search-results');
  let expandTimer;
  externalForm.elements.problem.addEventListener('input', () => {
    clearTimeout(expandTimer);
    expansions.replaceChildren();
    const query = externalForm.elements.problem.value.trim();
    if (!query) return;
    expandTimer = setTimeout(async () => {
      try {
        const response = await fetch('/api/papers/search-expansions?' + new URLSearchParams({q:query}));
        if (!response.ok) return;
        const terms = await response.json();
        if (externalForm.elements.problem.value.trim() !== query || !terms.length) return;
        expansions.append(el('span', '', '扩展词'));
        for (const value of terms) {
          const label = el('label');
          const item = document.createElement('input');
          item.type = 'checkbox'; item.name = 'terms'; item.value = value; item.checked = true;
          label.append(item, ' ' + value);expansions.append(label);
        }
      } catch { /* Suggestions are optional. */ }
    }, 300);
  });
  externalForm.addEventListener('submit', async event => {
    event.preventDefault();
    const submit = externalForm.querySelector('button[type=submit]');
    if (submit.disabled) return;
    const values = new FormData(externalForm);
    const body = {query:String(values.get('problem') || '').trim(), mode:values.get('mode'), arxiv:values.has('arxiv'),
      openFulltext:values.has('openFulltext'), terms:values.getAll('terms')};
    submit.disabled = true;
    outsideResults.replaceChildren();externalStatus.textContent = '正在查询外部论文…';
    try {
      const response = await fetch('/api/papers/external-search', {method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify(body)});
      const data = await response.json();
      if (!response.ok) throw Error(data.message || '外部检索暂时不可用。');
      const state = {OK:'已返回', PARTIAL:'仅返回部分结果', LIMITED:'达到额度或频率限制', FAILED:'暂时不可用', UNAVAILABLE:'未启用'};
      const summaries = Object.entries(data.sources).filter(([,value]) => value !== 'SKIPPED').map(([name,value]) => `${name} ${state[value] || value}`);
      externalStatus.textContent = [`${data.items.length} 项外部结果`, ...summaries].join(' · ');
      for (const work of data.items) {
        const row = el('li', 'result-card');
        row.append(el('h3', '', work.title));
        const info = [work.year, work.venue, work.doi].filter(Boolean).join(' · ');
        if (info) row.append(el('p', '', info));
        const versions = el('ul');
        for (const version of work.versions) {
          const entry = el('li');
          const title = version.published ? '正式发表版' : version.source === 'arXiv' ? '预印本' : '来源记录';
          entry.append(externalLink(`${version.source} · ${title}`, version.url));
          if (version.fulltextUrl) entry.append(' · ', externalLink('免费全文', version.fulltextUrl));
          versions.append(entry);
        }
        row.append(versions);outsideResults.append(row);
      }
    } catch (error) { externalStatus.textContent = error.message || '外部检索暂时不可用。'; }
    finally { submit.disabled = false; }
  });
  const topicLinks = [...document.querySelectorAll('[data-topic]')];
  const clearTopic = document.querySelector('[data-clear-topic]');
  let referenceRevision;
  const format = new Intl.NumberFormat('zh-CN');
  let activeRequest;

  function el(tag, className, value) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (value != null) node.textContent = String(value);
    return node;
  }

  function changedUrl(changes) {
    const url = new URL(location.href);
    for (const [name, value] of Object.entries(changes)) {
      if (Array.isArray(value)) {
        url.searchParams.delete(name);
        for (const item of value) url.searchParams.append(name, item);
      } else if (value == null || value === '') url.searchParams.delete(name);
      else url.searchParams.set(name, value);
    }
    url.hash = '';
    return url;
  }

  function navigate(url) {
    if (url.href !== location.href) history.pushState(null, '', url);
    render();
  }

  function routeLink(label, changes, className) {
    const link = el('a', className, label);
    link.href = changedUrl(changes);
    link.dataset.route = '';
    return link;
  }

  function externalLink(label, rawUrl) {
    try {
      const url = new URL(rawUrl);
      if (['https:', 'http:'].includes(url.protocol) && !url.username && !url.password) {
        const link = el('a', '', label);
        link.href = url.href;
        link.target = '_blank';
        link.rel = 'noopener noreferrer';
        return link;
      }
    } catch { /* Some historical source records have no usable URL. */ }
    return document.createTextNode(label);
  }

  function notice(heading, description, error = false) {
    const box = el('div', error ? 'error-state' : 'empty-state');
    box.append(el('h3', '', heading), el('p', '', description));
    return box;
  }

  function resetFilters() {
    return { q: null, variant: null, topic: null, type: null, from: null, to: null, sort: null, page: null, work: null, revision: null, keyword: null, complete: null,
      ...Object.fromEntries(advancedKeys.map(key => [key, null])) };
  }

  function directoryLink(label, values) {
    const link = el('a', 'page-link', label);
    link.href = 'directory.html?' + new URLSearchParams(values);
    return link;
  }

  async function referenceOptions() {
    if (!advanced.open) return;
    const revision = new URL(location.href).searchParams.get('revision');
    if (revision == null || revision === referenceRevision) return;
    const status = document.querySelector('#reference-status');
    try {
      const response = await fetch('/api/reference?' + new URLSearchParams({revision}), {signal:activeRequest.signal});
      if (!response.ok) throw new Error();
      const reference = await response.json();
      if (new URL(location.href).searchParams.get('revision') !== revision) return;
      const institution = form.elements.institution;
      const selected = institution.value;
      institution.replaceChildren(new Option('全部机构', ''));
      for (const row of reference.institutions) institution.add(new Option(row.name, row.id));
      if (selected && !Array.from(institution.options).some(o => o.value === selected)) institution.add(new Option(selected, selected));
      institution.value = selected;
      document.querySelector('#field-names').replaceChildren(...reference.fields.map(row => new Option(row.name, row.name)));
      status.textContent = '';
      referenceRevision = revision;
    } catch (e) { if (e.name !== 'AbortError') status.textContent = '暂时无法读取机构和领域选项，收起后重新展开可重试。'; }
  }
  advanced.addEventListener('toggle', referenceOptions);

  function agentControls(data, query) {
    const controls = el('p', 'search-suggestions');
    const variants = data.effectiveFilters?.variants || [];
    if (variants.length) {
      controls.append(el('span', '', '已加入扩展词 · ' + variants.join(' / ')),
        routeLink('清除扩展', { variant: null, page: null }, 'page-link'));
    } else if (data.searchGlossaryVariants?.length) {
      controls.append(routeLink('扩展检索', { variant: data.searchGlossaryVariants, page: null }, 'page-link'));
    } else if (data.searchAgentEnabled && query && query.length <= 160) {
      const button = el('button', 'secondary-button', '扩展检索');
      const status = el('span');
      status.setAttribute('role', 'status');
      button.type = 'button';
      button.addEventListener('click', async () => {
        const signal = activeRequest.signal;
        button.disabled = true;
        status.textContent = '正在生成多语种检索词…';
        try {
          const response = await fetch('/api/works/expansions', {
            method: 'POST', signal, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ q: query })
          });
          const plan = await response.json();
          if (signal.aborted) return;
          if (!response.ok) throw new Error(plan.message || '扩展检索暂时不可用');
          if (plan.queries.length) navigate(changedUrl({ variant: plan.queries, page: null }));
          else status.textContent = '没有可用的扩展词';
        } catch (error) {
          if (!signal.aborted) status.textContent = error.message || '扩展检索暂时不可用';
        } finally {
          button.disabled = false;
        }
      });
      controls.append(button, status);
    }
    return controls.hasChildNodes() ? [controls] : [];
  }

  function renderCatalog(data, state) {
    const topic = topicLinks.find(link => link.dataset.topic === state.get('topic'));
    const filtered = ['q', 'topic', 'type', 'from', 'to', ...advancedKeys].some(key => state.get(key));
    const suggestions = agentControls(data, state.get('q'));
    if (data.total > 0) {
      const scope = new URLSearchParams(state);
      for (const key of ['view','work','page','size','keyword']) scope.delete(key);
      scope.set('revision',data.revision);
      scope.set('view','network');
      const graph = el('a','page-link','查看当前范围共著网络');
      graph.href = 'directory.html?' + scope;
      suggestions.push(graph);
    }
    if (data.searchSuggestions?.length) {
      const options = el('p', 'search-suggestions', '可进一步检索');
      for (const query of data.searchSuggestions) {
        options.append(routeLink(query, { q: query, variant: null, page: null }, 'page-link'));
      }
      suggestions.push(options);
    }
    summary.textContent = data.quickSearch ? '' : topic
      ? topic.textContent + ' · 共 ' + format.format(data.total) + ' 篇论文'
      : '共 ' + format.format(data.total) + ' 项成果';
    if (data.quickSearch) {
      summary.textContent = topic ? topic.textContent + ' · 快速结果' : '快速结果';
      summary.append(' · ', routeLink('完整检索与精确总数', { complete: 'true', page: null }, 'page-link'));
    }
    if (data.exactLookup) {
      summary.prepend('精确匹配 · ');
      summary.append(' · ', routeLink('查看关键词匹配', { keyword: 'true', page: null }, 'page-link'));
    }
    if (!data.items.length) {
      if (data.page > 0) {
        const box = notice('这一页没有成果', '可以回到第一页查看当前检索结果。');
        box.append(routeLink('返回第一页', { page: null }, 'page-link'));
        results.replaceChildren(...suggestions, box);
      } else if (filtered) {
        const box = notice('没有匹配的成果', '试试缩短关键词、调整年份范围，或清除筛选重新检索。');
        box.append(routeLink('清除筛选', resetFilters(), 'page-link'));
        results.replaceChildren(...suggestions, box);
      } else {
        const label = data.dataset === 'demo' ? '该版本的演示目录' : '该版本的真实成果目录';
        const box = notice('暂无已发布成果', label + '暂时为空。成果发布后可重新查看最新目录。');
        box.append(routeLink('查看最新目录', { revision: null }, 'page-link'));
        results.replaceChildren(box);
      }
      return;
    }
    const cards = data.items.map(work => {
      const card = el('article', 'result-card');
      const badge = el('span', 'result-type', types[work.type] || '成果');
      badge.dataset.type = work.type;
      const title = el('h3', 'result-title');
      title.append(routeLink(work.title, { work: work.id }, 'result-link'));
      const people = (work.contributors || []).map(person => person.name).filter(Boolean).join('、');
      const meta = [people, work.venue, work.dateValue || work.year].filter(Boolean).join(' · ');
      card.append(badge, title);
      if (meta) card.append(el('p', 'result-meta', meta));
      if (work.expandedMatchQuery) card.append(el('p', 'result-match', '术语扩展命中 · ' + work.expandedMatchQuery));
      if (work.abstractSnippet) card.append(el('p', 'result-description', work.abstractSnippet));
      return card;
    });
    results.replaceChildren(...suggestions, ...cards);
    if (data.quickSearch) {
      if (data.page > 0) pagination.append(routeLink('上一页', { page: data.page === 1 ? null : data.page - 1 }, 'page-link'));
      pagination.append(el('span', 'page-count', '第 ' + (data.page + 1) + ' 页'));
      if (data.hasMore && (data.page + 1) * data.size <= 10000)
        pagination.append(routeLink('下一页', { page: data.page + 1 }, 'page-link'));
      return;
    }
    const pages = Math.ceil(data.total / data.size);
    if (pages > 1) {
      if (data.page > 0) pagination.append(routeLink('上一页', { page: data.page === 1 ? null : data.page - 1 }, 'page-link'));
      pagination.append(el('span', 'page-count', '第 ' + (data.page + 1) + ' / ' + format.format(pages) + ' 页'));
      if (data.page + 1 < pages && (data.page + 1) * data.size <= 10000) {
        pagination.append(routeLink('下一页', { page: data.page + 1 }, 'page-link'));
      }
    }
  }

  function addStatBar(list, label, count, max) {
    const row = el('li');
    const meter = el('meter');
    meter.max = Math.max(1,max);
    meter.value = count;
    meter.setAttribute('aria-label',label);
    row.append(el('span','',label),meter,el('strong','',format.format(count)));
    list.append(row);
  }

  function renderStats(data) {
    const grid = el('div', 'stat-grid');
    for (const [label, value] of data.metrics ? [
      ['成果总数', data.metrics.total], ['论文', data.metrics.papers],
      ['已知引用数的论文', data.metrics.citationKnown], ['开放获取论文', data.metrics.openPapers]
    ] : []) {
      const card = el('div', 'stat-card');
      card.append(el('span', '', label), el('strong', '', format.format(value)));
      grid.append(card);
    }
    statistics.replaceChildren(grid);
    if (data.metrics?.total === 0) {
      statistics.append(notice('暂无可统计的成果', '当前目录版本和筛选条件下没有已发布成果。'));
      return;
    }
    for (const [heading, rows, name] of [
      ['成果类型', data.types, row => types[row.type] || row.type],
      ['成果年份', data.years, row => row.year ?? '年份未知'],
      ['研究领域', data.fields, row => row.name],
      ['参与机构', data.institutions, row => row.name],
      ['按来源统计的引用次数', data.citations, row => row.source + '（覆盖 ' + format.format(row.covered) + ' 篇）']
    ]) {
      if (!rows?.length) continue;
      const section = el('section', 'stat-section');
      const list = el('ul', 'stat-list');
      for (const row of rows) {
        const item = el('li');
        item.append(row.sourceUrl ? externalLink(name(row), row.sourceUrl) : el('span', '', name(row)),
          el('strong', '', format.format(row.count)));
        list.append(item);
      }
      section.append(el('h3', '', heading), list);
      statistics.append(section);
    }
    if (data.paperThemes && data.metrics.papers > 0 && data.dataset === 'real') {
      const section = el('section', 'stat-section');
      const chart = el('ul','migration-bars');
      const processed = data.coverage.papersEnriched;
      const max = Math.max(1, ...data.paperThemes.map(row => row.count));
      chart.setAttribute('aria-label', '各研究主题的论文数量');
      for (const row of data.paperThemes) addStatBar(chart, row.name, row.count, max);
      section.append(el('h3','','论文主题分布'),
        el('p','','已处理 ' + format.format(processed) + ' / ' + format.format(data.metrics.papers) + ' 篇论文。同一篇可计入多个主题。'),
        chart);
      statistics.append(section);
    }
    if (data.statisticsStatus) {
      const pending = ['PROCESSING', 'BUSY'].includes(data.statisticsStatus);
      const status = notice(pending ? (data.metrics ? '正在计算详细统计' : '正在计算统计概览') : '统计暂未完成',
        pending ? data.notes || '正在按当前筛选和目录版本计算统计。' : '可以重新读取该版本的统计。');
      status.setAttribute('role', 'status');
      if (!pending) {
        const retry = el('button', 'page-link', '重试统计');
        retry.type = 'button';
        retry.addEventListener('click', render);
        status.append(retry);
      }
      statistics.append(status);
    }
    if (data.hotspots?.length) {
      const section = el('section', 'stat-section');
      const chart = el('ul','migration-bars');
      const topic = el('select');
      topic.setAttribute('aria-label','选择趋势词项');
      const trend = el('ul','migration-bars');
      for (const row of data.hotspots) {
        topic.add(new Option(row.term,row.term));
        addStatBar(chart,row.term,row.count,data.hotspots[0].count);
      }
      function updateTrend() {
        trend.replaceChildren();
        const points = new Map(data.hotspotTrend.filter(row => row.term === topic.value).map(row => [row.year,row.count]));
        for (const bucket of data.hotspotBuckets)
          addStatBar(trend,(bucket.year ?? '未知年份') + '（' + format.format(bucket.denominator) + ' 项）',points.get(bucket.year) || 0,bucket.denominator);
      }
      topic.addEventListener('change',updateTrend);
      updateTrend();
      section.append(el('h3','','词项热点'),el('p','','标题或摘要可分析成果 ' + format.format(data.hotspotDenominator) + ' 项'),
        chart,el('h3','','热点年度变化'),topic,trend);
      statistics.append(section);
    }
  }

  const detailLabels = {
    volume: '卷', issue: '期', articleNumber: '文章编号', pageOrArticleNumber: '页码或文章编号',
    publisher: '出版机构', jurisdiction: '司法辖区', grantEvidence: '授权依据', applicationDate: '申请日',
    publicationNumber: '公开号', grantPublicationNumber: '授权公告号', applicants: '申请人',
    patentees: '权利人', patentHoldersRaw: '公布的权利人', ipc: 'IPC 分类', legalStatus: '权利状态',
    legalStatusCheckedAt: '权利状态核验日', projectCategory: '项目类别', fundingAgency: '资助机构',
    startDate: '计划开始日', endDate: '计划结束日', hostInstitutionName: '依托单位', hostInstitution: '公布依托单位',
    awardName: '奖项名称', awardLevel: '奖级', level: '奖励等级', category: '奖励类别', awardingBody: '授奖机构', nominator: '提名者',
    awardeeInstitutions: '公布完成单位', completionUnitsRaw: '公布完成单位（原文）', nominators: '提名者', notice: '资料说明'
  };

  function renderDetail(work) {
    const header = el('header', 'detail-header');
    const badge = el('span', 'result-type', types[work.type] || '成果');
    badge.dataset.type = work.type;
    const heading = el('h1', 'detail-title', work.title);
    heading.tabIndex = -1;
    header.append(badge, heading, el('p', 'result-meta', (work.simulated ? '演示数据' : '真实数据') + ' · 目录 R' + work.revision));
    const actions = el('div', 'detail-actions');
    actions.append(routeLink('返回检索结果', { work: null, view: null }, 'page-link'));
    actions.append(directoryLink('反馈成果资料',{view:'feedback',kind:'WORK',id:work.id}));
    for (const [kind, label] of [['OUTCOME', '认领本人贡献'], ['CORRECTION', '申请题录纠错']]) {
      const link = el('a', 'page-link', label);
      link.href = 'account.html?' + new URLSearchParams({ kind, work: work.id, dataset: work.simulated ? 'demo' : 'real' });
      actions.append(link);
    }
    detail.replaceChildren(actions, header);
    const facts = el('dl', 'detail-facts');
    function fact(label, raw) {
      const value = Array.isArray(raw) ? raw.join('、') : raw;
      if (value == null || value === '' || typeof value === 'object' && !(value instanceof Node)) return;
      const dd = el('dd');
      dd.append(value instanceof Node ? value : String(value));
      facts.append(el('dt', '', label), dd);
    }
    fact(dates[work.dateKind] || '日期', work.dateValue || '未提供');
    fact('载体', work.venue);
    fact(identifiers[work.identifierType] || '编号', work.identifier);
    fact('主管机构', work.authority);
    if (work.doi) fact('DOI', externalLink(work.doi, 'https://doi.org/' + work.doi.split('/').map(encodeURIComponent).join('/')));
    const fields = work.details || {};
    if (fields.pages) fact('页码', fields.pages);
    else { fact('起始页', fields.firstPage); fact('结束页', fields.lastPage); }
    for (const [key, label] of Object.entries(detailLabels)) fact(label, fields[key]);
    fact('获奖对象类型', ({ PERSON: '个人', ORGANIZATION: '机构' })[fields.recipientType] || fields.recipientType);
    if (work.type === 'PAPER') {
      if (work.ccfJournal) fact('CCF 软件工程期刊', externalLink(`${work.ccfJournal.tier} 类`, work.ccfJournal.sourceUrl));
      fact('被引次数', work.citationCount == null ? '未知' : format.format(work.citationCount));
      fact('引用数据来源', work.citationSource);
      fact('开放获取', ({ OPEN: '已知开放', NOT_FOUND: '未发现', UNKNOWN: '未知' })[work.oaStatus] || '未知');
      const access = work.paperAccess || {};
      for (const [key, label] of [['publisherUrl', '出版页'], ['oaLandingPage', '开放获取页'], ['oaPdfUrl', '开放全文']]) {
        if (access[key]) fact(label, externalLink(label, access[key]));
      }
    }
    fact('研究领域', work.fields?.map(field => field.fieldName + (field.fieldSource === 'OPENALEX' ? '（OpenAlex）' :
      field.fieldSource === 'TEXT_RULE' ? '（题录规则推断）' : '')));
    fact('参与机构', work.institutions?.map(item => item.name));
    if (work.sourceInstitutions?.length) {
      const sources = document.createDocumentFragment();
      work.sourceInstitutions.forEach((item, index) => {
        if (index) sources.append('、');
        sources.append(externalLink(item.name, item.sourceUrl));
      });
      fact('来源匹配机构', sources);
    }
    fact('研究主题', work.paperThemes);
    if (work.lifecycleState === 'RETRACTED') fact('成果状态', '已撤回');
    detail.append(facts);
    function section(heading, body) {
      const box = el('section', 'detail-section');
      box.append(el('h3', '', heading), body);
      detail.append(box);
    }
    if (work.abstractText) section('摘要', el('p', '', work.abstractText));
    if (work.type === 'PAPER') {
      const access = work.paperAccess || {};
      const references = access.references || [];
      const body = el('div');
      const status = {
        UNKNOWN: '来源未提供参考文献清单。',
        KNOWN_EMPTY: '来源提供的清单为空。',
        PARTIAL: `已收录 ${references.length} 条，来源报告 ${access.referenceTotal} 条。`,
        AVAILABLE: `共 ${references.length} 条。`
      };
      body.append(el('p', '', status[access.referencesState] || status.UNKNOWN));
      if (access.referencesEvidenceUrl) body.append(externalLink(access.referencesSource || '参考文献来源', access.referencesEvidenceUrl));
      if (references.length) {
        const list = el('ol');
        for (const reference of references) {
          const entry = el('li');
          const label = reference.title || reference.local?.title || reference.doi || reference.openAlexId || reference.citation;
          if (reference.local) entry.append(routeLink(label, { work: reference.local.id, revision: work.revision, page: null }));
          else if (reference.publisherUrl || reference.sourceUrl) entry.append(externalLink(label, reference.publisherUrl || reference.sourceUrl));
          else entry.textContent = label;
          if (reference.citation && reference.citation !== label) entry.append(' · ' + reference.citation);
          list.append(entry);
        }
        body.append(list);
      }
      section('参考文献', body);
    }
    if (work.contributors?.length) {
      const list = el('ol');
      for (const person of work.contributors) {
        const item = el('li');
        if (person.scholarId) {
          item.append(directoryLink(person.name + '（' + person.scholarId + '）', {
            view:'scholar', revision:work.revision, id:person.scholarId, dataset:work.simulated ? 'demo' : 'real'
          }));
        } else item.append(person.name || '未署名');
        for (const label of [roles[person.role] || person.role, person.institutionName]) if (label) item.append(' · ' + label);
        list.append(item);
      }
      section('贡献者', list);
    }
    if (work.sources?.length) {
      const list = el('ul');
      for (const source of work.sources) {
        const item = el('li');
        item.append(externalLink(source.sourceName || '来源记录', source.sourceUrl));
        if (source.sourceKey) item.append(' · ' + source.sourceKey);
        list.append(item);
      }
      section('数据来源', list);
    }
    heading.focus({ preventScroll: true });
    if (detail.getBoundingClientRect().top < 0) detail.scrollIntoView({ block: 'start' });
  }

  function syncNavigation(view) {
    for (const section of document.querySelectorAll('[data-section]')) section.hidden = section.dataset.section !== view;
    for (const link of document.querySelectorAll('[data-view]')) {
      const target = link.dataset.view;
      link.href = changedUrl({ view: target === 'catalog' ? null : target, work: null });
      link.dataset.route = '';
      if (target === view || (target === 'catalog' && view === 'detail')) link.setAttribute('aria-current', 'page');
      else link.removeAttribute('aria-current');
    }
  }

  function showRevision(revision) {
    for (const node of document.querySelectorAll('[data-revision-label]')) {
      node.textContent = revision == null ? '读取中' : 'R' + revision;
    }
  }

  function syncTopics(topic) {
    for (const link of topicLinks) {
      const active = link.dataset.topic === topic;
      if (active) link.setAttribute('aria-current', 'true');
      else link.removeAttribute('aria-current');
      link.href = changedUrl({ topic: link.dataset.topic, type: 'PAPER', q: active ? new URL(location.href).searchParams.get('q') : null,
        variant: active ? new URL(location.href).searchParams.getAll('variant') : null,
        ...Object.fromEntries(Object.keys(typeFields).map(key => [key,null])),
        sort: 'year', field: null, work: null, view: null, page: null, revision: null });
    }
    clearTopic.hidden = !topic;
    clearTopic.href = changedUrl({ topic: null, work: null, page: null, revision: null });
    document.querySelector('[data-topic-hint]').hidden = !topic;
  }

  async function readCatalog(endpoint, params, signal) {
    const response = await fetch(endpoint + '?' + params, { signal, headers: { Accept: 'application/json', Prefer: 'respond-async' } });
    if (response.ok) return response.json();
    const problem = await response.json().catch(() => ({}));
    throw Object.assign(new Error(problem.message), { status: response.status, code: problem.code });
  }

  async function render() {
    activeRequest?.abort();
    const request = new AbortController();
    activeRequest = request;
    const state = new URL(location.href).searchParams;
    const workId = state.get('work');
    const view = workId ? 'detail' : state.get('view') === 'statistics' ? 'statistics' : 'catalog';
    const dataset = state.get('dataset') === 'demo' ? 'demo' : 'real';
    const topic = state.get('topic');
    form.elements.dataset.value = dataset;
    for (const key of advancedKeys) {
      const control = form.elements.namedItem(key);
      const value = state.get(key) || '';
      if (control.type === 'checkbox') control.checked = value === 'true';
      else if (Object.hasOwn(typeFields,key)) control.value = state.getAll(key).join('\n');
      else {
        if (key === 'institution' && value && !Array.from(control.options).some(o => o.value === value)) control.add(new Option(value,value));
        control.value = value;
      }
    }
    for (const key of multiKeys) form.elements.namedItem('extra_' + key).value = state.getAll(key).slice(1).join('\n');
    if (advancedKeys.some(key => state.has(key))) advanced.open = true;
    const target = view === 'detail' ? detail : view === 'statistics' ? statistics : results;
    syncNavigation(view);
    syncTopics(topic);
    showRevision(state.get('revision'));
    for (const node of document.querySelectorAll('[data-dataset-label]')) node.textContent = dataset === 'demo' ? '演示数据' : '真实数据';
    for (const [field, value] of Object.entries({
      q: state.get('q') || '', type: state.get('type') || (topic ? 'PAPER' : ''), sort: state.get('sort') || 'relevance',
      size: pageSizes.includes(state.get('size')) ? state.get('size') : '10',
      fromYear: state.get('from') || '', toYear: state.get('to') || ''
    })) form.elements.namedItem(field).value = value;
    updateTypeFilters();
    form.elements.namedItem('toYear').setCustomValidity('');
    pagination.replaceChildren();
    summary.textContent = '';
    target.setAttribute('aria-busy', 'true');
    target.replaceChildren(el('p', 'loading-state', '正在读取…'));
    const params = new URLSearchParams();
    const revision = state.get('revision');
    if (revision !== null) params.set('revision', revision);
    if (!workId) {
      params.set('dataset', dataset);
      for (const key of ['q', 'topic', 'type', 'from', 'to', 'sort', ...advancedKeys])
        for (const value of state.getAll(key)) if (value) params.append(key, value);
      const variants = state.getAll('variant');
      for (const variant of variants) params.append('variant', variant);
      if (view === 'catalog') {
        if (state.get('q') && !variants.length && state.get('keyword') !== 'true') params.set('preferExact', 'true');
        if (state.get('complete') !== 'true' && dataset === 'real') params.set('quick', 'true');
        params.set('size', form.elements.size.value);
        params.set('page', state.get('page') || '0');
      }
    }
    const endpoint = workId ? '/api/works/' + encodeURIComponent(workId) : view === 'statistics' ? '/api/statistics' : '/api/works';
    try {
      let data = await readCatalog(endpoint, params, request.signal);
      if (data.searchStatus) {
        params.delete('quick');
        target.replaceChildren(el('p', 'loading-state', '检索范围较大，正在计算精确结果…'));
        params.set('revision', data.revision);
        const deadline = Date.now() + 360000;
        while (data.searchStatus === 'PROCESSING' && Date.now() < deadline) {
          await new Promise(resolve => setTimeout(resolve, 3000));
          if (request.signal.aborted) return;
          data = await readCatalog(endpoint, params, request.signal);
        }
        if (data.searchStatus) throw new Error('宽范围检索暂未完成，请稍后重试。');
      }
      if (request.signal.aborted) return;
      if (workId && Boolean(data.simulated) !== (dataset === 'demo')) throw Object.assign(new Error(), { status: 404 });
      if (data.revision != null && String(data.revision) !== state.get('revision')) {
        history.replaceState(null, '', changedUrl({ revision: data.revision }));
        syncNavigation(view);
      }
      showRevision(data.revision);
      referenceOptions();
      if (view === 'catalog') renderCatalog(data, state);
      else if (view === 'statistics') {
        renderStats(data);
        params.set('revision', data.revision);
        target.removeAttribute('aria-busy');
        const deadline = Date.now() + 360000;
        let current = data;
        while (['PROCESSING', 'BUSY'].includes(current.statisticsStatus)) {
          await new Promise(resolve => setTimeout(resolve, 3000));
          if (request.signal.aborted) return;
          if (Date.now() >= deadline) {
            renderStats({ ...current, statisticsStatus: 'DELAYED' });
            break;
          }
          try {
            const update = await readCatalog(endpoint, params, request.signal);
            if (request.signal.aborted) return;
            if (update.statisticsStatus !== current.statisticsStatus || Boolean(update.metrics) !== Boolean(current.metrics)
                || Boolean(update.coverage) !== Boolean(current.coverage)) renderStats(update);
            current = update;
          } catch (error) {
            if (request.signal.aborted) return;
            if (error.status === 410) throw error;
            renderStats({ ...current, statisticsStatus: 'DELAYED' });
            break;
          }
        }
      }
      else renderDetail(data);
      if (view === 'catalog') {
        const scope = new URLSearchParams(params);
        for (const key of ['preferExact','quick','page','size']) scope.delete(key);
        scope.set('revision',data.revision);
        try {
          sessionStorage.setItem('academic-last-catalog',scope);
          sessionStorage.setItem('academic-catalog-resume',location.search);
        } catch { /* Catalog still works without session storage. */ }
      }
    } catch (error) {
      if (request.signal.aborted) return;
      const messages = {
        400: ['检索参数无效', error.message || '请检查检索词和年份范围后重新检索。'],
        404: ['未找到这项成果', '这项成果在当前数据集和目录版本中不可用。'],
        410: ['目录版本已过期', '请切换至最新版本，再查看相同条件下的成果。']
      };
      const [title, message] = error.code === 'WORK_REMOVED' ? ['该成果已移除', '可以返回目录查看其他已发布成果。']
        : messages[error.status] || ['暂时无法读取数据', error.message || '请检查网络连接后重试。'];
      const box = notice(title, message, true);
      if (revision == null) for (const node of document.querySelectorAll('[data-revision-label]')) node.textContent = '未获取';
      if (error.status === 410) box.append(routeLink('查看最新目录', { work: null, page: null, revision: null }, 'page-link'));
      else if (error.status === 404) box.append(routeLink('返回检索结果', { work: null, view: null }, 'page-link'));
      else if (error.status === 400) box.append(routeLink('重置检索', resetFilters(), 'page-link'));
      else {
        const retry = el('button', 'page-link', '重试');
        retry.type = 'button';
        retry.addEventListener('click', render);
        box.append(retry);
      }
      target.replaceChildren(box);
    } finally {
      if (!request.signal.aborted) target.removeAttribute('aria-busy');
    }
  }

  const toYear = form.elements.namedItem('toYear');
  form.addEventListener('input', () => { toYear.setCustomValidity(''); updateTypeFilters(); });
  form.addEventListener('submit', event => {
    event.preventDefault();
    const values = new FormData(form);
    const from = values.get('fromYear');
    const to = values.get('toYear');
    toYear.setCustomValidity(from && to && Number(from) > Number(to) ? '结束年份不能早于起始年份。' : '');
    if (!form.reportValidity()) return;
    const filters = Object.fromEntries(advancedKeys.map(key => {
      const control = form.elements.namedItem(key);
      if (control.type === 'checkbox') return [key,values.has(key) ? 'true' : null];
      if (Object.hasOwn(typeFields,key)) return [key,control.parentElement.hidden ? null : splitLines(values.get(key))];
      return [key,(values.get(key) || '').trim()];
    }));
    for (const key of multiKeys) filters[key] = [...new Set([String(values.get(key) || '').trim(), ...splitLines(values.get('extra_' + key))].filter(Boolean))];
    navigate(changedUrl({
      q: (values.get('q') || '').trim(), variant: null, type: values.get('type'), from, to, dataset: values.get('dataset') === 'demo' ? 'demo' : null,
      topic: values.get('type') === 'PAPER' ? new URL(location.href).searchParams.get('topic') : null,
      ...filters, size:values.get('size') === '10' ? null : values.get('size'),
      sort: values.get('sort') === 'relevance' ? null : values.get('sort'), work: null, page: null, revision: null, keyword: null, complete: null
    }));
  });
  document.addEventListener('click', event => {
    const reset = event.target.closest('[data-reset-search]');
    if (reset) { event.preventDefault(); navigate(changedUrl(resetFilters())); return; }
    const link = event.target.closest('a[data-route]');
    if (!link || event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.shiftKey || event.altKey || event.metaKey) return;
    event.preventDefault();
    navigate(new URL(link.href));
  });
  window.addEventListener('popstate', render);
  render();
})();
