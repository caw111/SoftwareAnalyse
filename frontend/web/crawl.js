import { mountQuotaAccounts } from './openalex-quota.js';

const crawlApi = '/api/admin/crawl';
const states = {PENDING:'待启动', RUNNING:'采集中', RETRYING:'等待重试', SUCCESS:'已完成', FAILED:'失败', STOPPED:'已停止'};
const completion = {SOURCE_EXHAUSTED:'已读完指定范围', LIMIT_REACHED:'已达到采集上限'};

function element(tag, label, className) {
  const node = document.createElement(tag);
  if (label != null) node.textContent = label;
  if (className) node.className = className;
  return node;
}

function button(label, handle, primary = false) {
  const node = element('button', label, primary ? 'primary-button' : 'secondary-button');
  node.type = 'button';
  node.onclick = handle;
  return node;
}

function setFields(group, visible) {
  group.hidden = !visible;
  for (const control of group.querySelectorAll('input, select')) control.disabled = !visible;
}

function createParameters(form) {
  const values = new FormData(form);
  const text = name => String(values.get(name) || '').trim();
  const single = text('scope') === 'doi';
  const maxRecords = single ? 1 : Number(text('maxRecords'));
  const pageSize = single ? 1 : Math.min(maxRecords, Number(text('pageSize')));
  const maxPages = Math.ceil(maxRecords / pageSize);
  const sourceId = text('sourceId');
  if (maxPages > 100) throw Error('每个任务最多 100 页，请增加每页条数或减少采集上限。');
  if (sourceId === 'openalex' && maxRecords % pageSize !== 0) throw Error('OpenAlex 的采集上限须为每页条数的整数倍。');
  const params = {sourceId, mode:'BOUNDED', maxRecords, pageSize, maxPages};
  for (const name of ['batchId','doi','issn','query','fromDate','untilDate']) {
    if (text(name)) params[name] = text(name);
  }
  for (const name of ['fromPublicationYear','toPublicationYear']) {
    if (text(name)) params[name] = Number(text(name));
  }
  if (params.fromPublicationYear > params.toPublicationYear) throw Error('出版起始年不能晚于截止年。');
  if (params.fromDate && params.untilDate) {
    const days = (Date.parse(params.untilDate) - Date.parse(params.fromDate)) / 86400000;
    if (days < 0 || days > 30) throw Error('索引起止日期须覆盖 1 至 31 天。');
  }
  if (!params.batchId && !params.doi && !params.issn && !params.query) throw Error('请填写本任务的 DOI、ISSN 或检索关键词。');
  return params;
}

export function mountCrawl(container, {request, onBack, signal}) {
  container.innerHTML = `
    <div class="desk-heading"><h2>来源采集</h2></div>
    <form class="desk-form" aria-label="创建采集任务">
      <div class="form-grid">
        <label class="field">数据来源<select name="sourceId" required></select></label>
        <p data-source-info></p>
        <label class="field" data-group="scope">采集方式<select name="scope"><option value="doi">单篇 DOI</option><option value="search">期刊或关键词</option></select></label>
        <label class="field" data-group="doi">论文 DOI<input name="doi" maxlength="300" placeholder="10.1038/nphys1170" required></label>
        <label class="field" data-group="batch">登记的公告批次<select name="batchId" required></select></label>
        <label class="field" data-group="issn">期刊 ISSN<input name="issn" maxlength="9" placeholder="0098-5589" pattern="[0-9]{4}-[0-9]{3}[0-9Xx]"></label>
        <label class="field" data-group="query">检索关键词<input name="query" maxlength="200"></label>
        <label class="field" data-group="dates">索引起始日期（UTC）<input name="fromDate" type="date" required></label>
        <label class="field" data-group="dates">索引截止日期（UTC）<input name="untilDate" type="date" required></label>
        <label class="field" data-group="years">出版起始年（可选）<input name="fromPublicationYear" type="number" min="1000" max="2200"></label>
        <label class="field" data-group="years">出版截止年（可选）<input name="toPublicationYear" type="number" min="1000" max="2200"></label>
        <label class="field" data-group="budget">最多处理条数<input name="maxRecords" type="number" value="10" min="1" max="10000" required></label>
        <label class="field" data-group="budget">每页条数<input name="pageSize" type="number" value="10" min="1" max="100" required></label>
      </div>
      <button type="submit" class="primary-button" disabled>创建任务</button>
    </form>
    <section aria-label="OpenAlex 账户额度" data-quota-accounts></section>
    <section id="crawl-schedule" hidden aria-labelledby="crawl-schedule-title">
      <h3 id="crawl-schedule-title">期刊定时更新</h3>
      <p id="crawl-schedule-state"></p>
      <form id="crawl-schedule-form" class="desk-form" aria-labelledby="crawl-schedule-title">
        <label data-enable-source hidden><input type="checkbox" name="enabled"> 启用当前来源</label>
        <label><input type="checkbox" name="scheduleEnabled"> 启用服务器定时采集</label>
        <div class="form-grid">
          <label class="field">定时更新的期刊 ISSN<input name="scheduleIssn" maxlength="9" pattern="[0-9]{4}-[0-9]{3}[0-9Xx]" placeholder="0098-5589"></label>
          <label class="field">定时采集的主题关键词<input name="scheduleQuery" maxlength="200" placeholder="software engineering"></label>
          <label class="field">更新间隔（分钟）<input name="scheduleEveryMinutes" type="number" min="60" max="10080" required></label>
          <label class="field">首次回溯天数<input name="scheduleLookbackDays" type="number" min="1" max="31" required></label>
          <label class="field">每次最多页数<input name="scheduleMaxPages" type="number" min="1" max="100" required></label>
          <label class="field">定时采集每页条数<input name="schedulePageSize" type="number" min="1" max="100" required></label>
        </div>
        <button type="submit" class="primary-button">保存定时计划</button>
      </form>
    </section>
    <p class="notice" role="status" data-notice></p>
    <div class="desk-heading"><h3>采集任务</h3><button type="button" class="secondary-button" data-refresh>刷新任务</button></div>
    <div class="claim-list" data-tasks></div>
    <div class="desk-pagination" data-pagination></div>
    <section aria-labelledby="paper-documents-title">
      <div class="desk-heading"><h3 id="paper-documents-title">开放论文全文</h3><button type="button" class="secondary-button" data-document-refresh>刷新采集状态</button></div>
      <p>从库内论文已登记的 arXiv 开放版本获取 HTML 或 PDF。每个文件最多 8 MiB。</p>
      <form id="paper-document-form" class="desk-form" aria-labelledby="paper-documents-title">
        <div class="form-grid">
          <label class="field">库内论文 ID 或 DOI<input name="paper" maxlength="500" required></label>
          <label class="field">文件格式<select name="format"><option>PDF</option><option>HTML</option></select></label>
        </div>
        <label><input type="checkbox" name="scheduled"> 每天检查该文件是否更新</label>
        <button type="submit" class="primary-button">开始采集</button>
      </form>
      <p class="notice" role="status" data-document-notice></p>
      <div class="claim-list" data-documents></div>
    </section>`;
  const form = container.querySelector('form');
  mountQuotaAccounts(container.querySelector('[data-quota-accounts]'),request,signal);
  const inputs = form.elements;
  const submit = form.querySelector('[type="submit"]');
  const notice = container.querySelector('[data-notice]');
  const list = container.querySelector('[data-tasks]');
  const pager = container.querySelector('[data-pagination]');
  const refresh = container.querySelector('[data-refresh]');
  const schedule = container.querySelector('#crawl-schedule');
  const scheduleForm = schedule.querySelector('form');
  const settings = scheduleForm.elements;
  const saveSchedule = scheduleForm.querySelector('button');
  const numericSettings = ['scheduleEveryMinutes','scheduleLookbackDays','schedulePageSize','scheduleMaxPages'];
  let scheduleSource, sourceRead = 0;
  const pending = new Set();
  let sources = [], page = 0, lastRead = 0, timer, active = true, creating = false;
  function dispose() { active = false; clearTimeout(timer); }
  signal?.addEventListener('abort', dispose, {once:true});
  container.querySelector('.desk-heading').append(button('返回工作台', () => { dispose(); onBack(); }));
  const today = new Date();
  inputs.untilDate.max = inputs.fromDate.max = inputs.untilDate.value = today.toISOString().slice(0, 10);
  inputs.fromDate.value = new Date(today.getTime() - 6 * 86400000).toISOString().slice(0, 10);

  function renderSchedule(source) {
    schedule.hidden = !source?.supportsSchedule;
    if (schedule.hidden || source === scheduleSource) return;
    scheduleSource = source;
    const openalex = source.id === 'openalex';
    schedule.querySelector('#crawl-schedule-title').textContent = openalex ? 'OpenAlex 论文定时更新' : '期刊定时更新';
    setFields(settings.scheduleIssn.closest('label'), !openalex);
    setFields(settings.scheduleQuery.closest('label'), openalex);
    setFields(settings.scheduleLookbackDays.closest('label'), !openalex);
    settings.enabled.checked = source.enabled;
    scheduleForm.querySelector('[data-enable-source]').hidden = source.enabled;
    settings.scheduleEnabled.checked = source.scheduleEnabled;
    settings.scheduleEnabled.disabled = openalex && !source.apiKeyConfigured && !source.scheduleEnabled;
    settings.scheduleIssn.value = source.scheduleIssn;
    settings.scheduleQuery.value = source.scheduleQuery || '';
    settings.scheduleEnabled.onchange();
    for (const name of numericSettings) settings[name].value = source[name];
    const next = new Date(source.nextScheduleAt).toLocaleString('zh-CN',{hour12:false});
    schedule.querySelector('#crawl-schedule-state').textContent = source.scheduleEnabled
      ? `已启用 · ${openalex ? source.scheduleQuery : source.scheduleIssn} · 每 ${source.scheduleEveryMinutes} 分钟 · 预计下次检查 ${next}（本地时间）`
      : '定时计划已关闭。';
    if (openalex) schedule.querySelector('#crawl-schedule-state').append(' 每次按出版日期从新到旧采集符合关键词的论文，直到达到本次预算。');
  }

  function renderSource() {
    const source = sources.find(item => item.id === inputs.sourceId.value);
    const crossref = source?.id === 'crossref', openalex = source?.id === 'openalex';
    const single = crossref && inputs.scope.value === 'doi';
    const windowed = crossref && !single;
    const groups = {scope:crossref, doi:single, batch:source?.scopeKind === 'REGISTERED_BATCH', issn:windowed,
      query:windowed || openalex, dates:windowed, years:windowed || openalex, budget:!!source && !single};
    for (const label of form.querySelectorAll('[data-group]')) setFields(label, groups[label.dataset.group]);
    inputs.query.required = openalex;
    const previousBatch = inputs.batchId.value;
    inputs.batchId.replaceChildren(...(source?.batches || []).map(b => new Option(b.label, b.id)));
    if (source?.batches?.some(b => b.id === previousBatch)) inputs.batchId.value = previousBatch;
    const status = [];
    if (source) {
      status.push(source.enabled ? '来源已启用' : '来源已停用');
      if (openalex) status.push(source.apiKeyConfigured ? '服务器已配置 OpenAlex 密钥' : '请先在服务器配置 OpenAlex 密钥');
      if (windowed) status.push('填写 ISSN 或关键词，索引日期最多覆盖 31 天');
    }
    container.querySelector('[data-source-info]').textContent = status.join(' · ');
    submit.disabled = !source?.enabled || (openalex && !source.apiKeyConfigured) || creating;
    renderSchedule(source);
  }

  settings.scheduleEnabled.onchange = () => {
    settings.scheduleIssn.required = !settings.scheduleIssn.disabled && settings.scheduleEnabled.checked;
    settings.scheduleQuery.required = !settings.scheduleQuery.disabled && settings.scheduleEnabled.checked;
  };
  scheduleForm.onsubmit = async event => {
    event.preventDefault();
    if (saveSchedule.disabled || schedule.hidden || !scheduleSource) return;
    const source = scheduleSource;
    const body = {version:source.configVersion, enabled:settings.enabled.checked, minIntervalMs:source.minIntervalMs,
      scheduleEnabled:settings.scheduleEnabled.checked, scheduleIssn:settings.scheduleIssn.value.trim().toUpperCase()};
    if (body.scheduleEnabled && !body.enabled) {
      notice.textContent = '请先勾选“启用当前来源”，再保存定时计划。';
      return;
    }
    if (source.id === 'openalex') {
      body.scheduleQuery = settings.scheduleQuery.value.trim();
      if (body.scheduleEnabled && (!source.apiKeyConfigured || !body.scheduleQuery)) {
        notice.textContent = source.apiKeyConfigured ? '请填写定时采集的主题关键词。' : '请先在服务器配置 OpenAlex 密钥。';
        return;
      }
    }
    for (const name of numericSettings) body[name] = settings[name].valueAsNumber;
    ++sourceRead;
    scheduleForm.inert = saveSchedule.disabled = refresh.disabled = true;
    try {
      const updated = await request(crawlApi + '/sources/' + encodeURIComponent(source.id) + '/settings', {method:'POST', body, signal});
      if (!active) return;
      sources = sources.map(item => item.id === source.id ? {...item,...updated} : item);
      renderSource();
      notice.textContent = '定时计划已保存。';
    } catch (error) {
      if (!active) return;
      notice.textContent = error.message;
      if (error.status === 409) await loadSources();
    } finally {
      scheduleForm.inert = saveSchedule.disabled = refresh.disabled = false;
    }
  };

  async function start(task) {
    if (pending.has(task.id)) return;
    pending.add(task.id);
    try {
      await request(crawlApi + '/tasks/' + encodeURIComponent(task.id) + '/actions',
        {method:'POST', body:{action:'START', version:task.version}, signal});
      if (active) notice.textContent = '任务已启动。服务器将在采集后发布成果。';
    } catch (error) {
      if (active) notice.textContent = error.message;
    } finally {
      pending.delete(task.id);
      if (active) loadTasks();
    }
  }

  function renderTask(task) {
    const source = sources.find(item => item.id === task.sourceId);
    const batch = source?.batches?.find(item => item.id === task.batchId);
    const row = element('article', null, 'desk-panel');
    const heading = element('div', null, 'desk-heading');
    const batchLimit = task.mode === 'BACKFILL' && task.errorCode === 'LIMIT_REACHED';
    const state = task.stopRequested && task.state === 'RUNNING' ? '等待停止'
      : task.runnable && task.state === 'PENDING' ? '排队中'
      : batchLimit ? '分批读取完成' : states[task.state] || task.state;
    heading.append(element('strong', source?.name || task.sourceId), element('span',state,'state-tag'));
    const cs = task.openAlexFieldId === 17 || task.scopeKey === 'openalex:primary_topic.field.id:17';
    const partitions = {AI_SOFTWARE:'人工智能与软件', OTHER_CS:'其他子领域'};
    const field = cs ? ['计算机科学',partitions[task.openAlexPartition]].filter(Boolean).join(' · ') : '';
    const scope = task.doi || batch?.label || [task.issn, task.queryText || field].filter(Boolean).join(' · ') || task.batchId;
    const dateLabel = task.mode === 'BACKFILL' ? '补采出版日期 ' : '';
    const range = [!task.doi && task.fromDate ? dateLabel + task.fromDate + ' 至 ' + task.untilDate : '',
      scope, '上限 ' + task.maxRecords + ' 条',new Date(task.createdAt).toLocaleString('zh-CN',{hour12:false})];
    row.append(heading, element('p',range.filter(Boolean).join(' · '),'material-data'));
    const counts = [['已获取','received'],['新增','inserted'],['更新','updated'],['未变','unchanged'],['排除','excluded'],['冲突','conflicts']];
    row.append(element('p',counts.map(([label,key]) => label + ' ' + (task[key] ?? 0)).join(' · ')));
    if (batchLimit) row.append(element('p','本批已达到上限，后续批次可从已保存的断点继续。'));
    else if (task.errorCode || task.errorMessage) row.append(element('p',[task.errorCode,task.errorMessage].filter(Boolean).join(' · '),'notice'));
    else if (task.completionReason) row.append(element('p', completion[task.completionReason] || task.completionReason));
    if (source?.enabled && source.available && !(source.id === 'openalex' && !source.apiKeyConfigured)
        && task.state === 'PENDING' && !task.runnable && !task.stopRequested) {
      const launch = button('启动采集', () => { launch.disabled = true; start(task); },true);
      launch.disabled = pending.has(task.id);
      row.append(launch);
    }
    if (task.publicationRevision > 0) {
      const link = element('a','查看该版本公开目录');
      const params = new URLSearchParams({dataset:'real',revision:task.publicationRevision});
      if (source?.outcomeType) params.set('type',source.outcomeType);
      if (task.doi) params.set('q',task.doi);
      link.href = 'index.html?' + params;
      link.target = '_blank';
      link.rel = 'noopener';
      row.append(link);
    }
    return row;
  }

  async function loadTasks() {
    clearTimeout(timer);
    const version = ++lastRead;
    const pageSize = 10;
    try {
      const result = await request(crawlApi + '/tasks?page=' + page + '&size=' + pageSize, {signal});
      if (!active || version !== lastRead) return;
      list.replaceChildren(...result.items.map(renderTask));
      if (!result.items.length) list.textContent = '暂无采集任务。';
      const prev = button('上一页',() => {page--; loadTasks();});
      const next = button('下一页',() => {page++; loadTasks();});
      prev.disabled = page === 0;
      next.disabled = (page + 1) * pageSize >= result.total;
      pager.replaceChildren(prev, element('span','第 ' + (page + 1) + ' 页 · 共 ' + result.total + ' 个任务'), next);
      if (result.items.some(t => t.runnable && ['PENDING','RUNNING','RETRYING'].includes(t.state))) {
        timer = setTimeout(loadTasks,5000);
      }
    } catch (error) {
      if (active && version === lastRead) notice.textContent = error.message;
    }
  }

  async function loadSources() {
    const version = ++sourceRead;
    try {
      const records = await request(crawlApi + '/sources', {signal});
      if (!active || version !== sourceRead) return;
      sources = records;
      const previous = inputs.sourceId.value || 'crossref';
      const selectable = sources.filter(source => source.available && !source.deprecated);
      inputs.sourceId.replaceChildren(...selectable.map(source => new Option(source.name,source.id)));
      if (selectable.some(s => s.id === previous)) inputs.sourceId.value = previous;
      renderSource();
      await loadTasks();
    } catch (error) { if (active && version === sourceRead) notice.textContent = error.message; }
  }
  inputs.scope.onchange = inputs.sourceId.onchange = renderSource;
  refresh.onclick = loadSources;
  form.onsubmit = async event => {
    event.preventDefault();
    if (submit.disabled) return;
    try {
      const body = createParameters(form);
      creating = true;
      submit.disabled = true;
      await request(crawlApi + '/tasks', {method:'POST', body, signal});
      if (!active) return;
      notice.textContent = '已创建任务。请核对下方任务范围，点击“启动采集”。';
      page = 0;
      await loadTasks();
    } catch (error) { if (active) notice.textContent = error.message; }
    finally { creating = false; if (active) renderSource(); }
  };
  const documentApi = crawlApi + '/paper-documents';
  const documentNotice = container.querySelector('[data-document-notice]');
  const documentList = container.querySelector('[data-documents]');
  const documentForm = container.querySelector('#paper-document-form');
  async function loadDocuments() {
    try {
      const files = await request(documentApi, {signal});
      if (!active) return;
      documentList.replaceChildren();
      const labels = {QUEUED:'排队中', RUNNING:'采集中', AVAILABLE:'已保存', STOPPED:'已停止',
        ROBOTS_DENIED:'来源规则限制', SOURCE_BUSY:'来源繁忙', SOURCE_DENIED:'来源拒绝访问',
        FORMAT_UNAVAILABLE:'来源无此格式', SOURCE_CHANGED:'论文开放状态已变更', RESPONSE_TOO_LARGE:'文件超过上限', NETWORK_ERROR:'来源网络异常'};
      for (const file of files) {
        const item = element('article', null, 'claim-card');
        item.append(element('h4', `${file.title} · ${file.format}`));
        item.append(element('p', [labels[file.state] || file.state, file.scheduled ? '每天检查' : '单次采集',
          file.nextRunAt && `下次尝试 ${new Date(file.nextRunAt).toLocaleString()}`,
          file.fetchedAt && `上次保存 ${new Date(file.fetchedAt).toLocaleString()}`].filter(Boolean).join(' · ')));
        const extracted = file.metadata;
        if (extracted) {
          const properties = [extracted.title, extracted.author, extracted.publicationDate, extracted.pages && `${extracted.pages} 页`].filter(Boolean);
          if (properties.length) item.append(element('p', `文件元数据 · ${properties.join(' · ')}`));
        }
        const source = element('a', 'arXiv 原文');
        source.href = file.sourceUrl; source.target = '_blank'; source.rel = 'noopener noreferrer';
        item.append(source);
        if (file.fetchedAt) item.append(button('下载已保存文件', async () => {
          try {
            const data = await request(`${documentApi}/${encodeURIComponent(file.workId)}/${file.format}`, {signal});
            const bytes = Uint8Array.from(atob(data.contentBase64), character => character.charCodeAt(0));
            const url = URL.createObjectURL(new Blob([bytes], {type:'application/octet-stream'}));
            const link = element('a'); link.href = url; link.download = `${file.workId}.${file.format.toLowerCase()}`;
            link.click(); setTimeout(() => URL.revokeObjectURL(url),1000);
          } catch (error) { if (active) documentNotice.textContent = error.message; }
        }));
        if (file.nextRunAt && file.state !== 'RUNNING') item.append(button('停止后续采集', async () => {
          try {
            await request(documentApi, {method:'POST', signal, body:{paper:file.workId, format:file.format, scheduled:false, fetchNow:false}});
            await loadDocuments();
          } catch (error) { if (active) documentNotice.textContent = error.message; }
        }));
        documentList.append(item);
      }
      if (!files.length) documentList.append(element('p', '暂无全文采集记录。'));
    } catch (error) { if (active) documentNotice.textContent = error.message; }
  }
  documentForm.onsubmit = async event => {
    event.preventDefault();
    const submitDocument = documentForm.querySelector('button');
    if (submitDocument.disabled) return;
    submitDocument.disabled = true;
    const {paper, format, scheduled} = documentForm.elements;
    try {
      await request(documentApi, {method:'POST', signal, body:{paper:paper.value.trim(), format:format.value, scheduled:scheduled.checked, fetchNow:true}});
      if (active) documentNotice.textContent = '已加入队列，刷新可查看进度。';
      await loadDocuments();
    } catch (error) { if (active) documentNotice.textContent = error.message; }
    finally { submitDocument.disabled = false; }
  };
  container.querySelector('[data-document-refresh]').onclick = loadDocuments;
  renderSource();
  loadSources();
  loadDocuments();
  return dispose;
}
