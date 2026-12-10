const adminApi = '/api/admin/crawl/openalex-quotas';
const personalApi = '/api/me/openalex-quota';
const statusText = {
  OK:'已查询', UNCHECKED:'尚未查询', NOT_CONFIGURED:'未配置项目密钥', EXPIRED:'额度已重置，请重新查询',
  INVALID_KEY:'OpenAlex 拒绝了此密钥', INVALID_RESPONSE:'额度数据不完整', RATE_LIMITED:'查询受限，请稍后再试',
  UPSTREAM_UNAVAILABLE:'查询服务暂不可用', KEY_UNAVAILABLE:'服务器无法读取授权密钥'
};
const columns = ['今日预算（USD）','今日已用（USD）','今日剩余（USD）','重置时间','最近查询'];
const date = value => value == null ? '—' : new Date(value).toLocaleString('zh-CN',{hour12:false});
const amount = value => value == null ? '—' : String(value);
function facts(account) {
  return [amount(account.dailyBudgetUsd),amount(account.dailyUsedUsd),amount(account.dailyRemainingUsd),
    date(account.resetsAt),date(account.checkedAt)];
}
function textNode(tag, value) {
  const node = document.createElement(tag);
  node.textContent = value;
  return node;
}

export function mountQuotaAccounts(panel, request, signal) {
  panel.innerHTML = `
    <div class="desk-heading"><h3>OpenAlex 账户额度</h3><div class="action-bar">
      <button class="secondary-button" type="button" data-list>刷新账户列表</button>
      <button class="primary-button" type="button" data-all>查询全部额度</button></div></div>
    <p>显示项目账户和成员已授权的账户。金额以美元计，时间为本地时间。</p>
    <p class="notice" role="status"></p>
    <div class="quota-table-wrap"><table class="quota-table"><thead><tr></tr></thead><tbody></tbody></table></div>`;
  const heading = panel.querySelector('thead tr');
  for (const label of ['账户',...columns,'状态','操作']) {
    const th = textNode('th',label);
    th.scope = 'col';
    heading.append(th);
  }
  const list = panel.querySelector('tbody');
  const notice = panel.querySelector('[role=status]');
  const reload = panel.querySelector('[data-list]');
  const all = panel.querySelector('[data-all]');
  let loading = false, individual = 0;
  function setControls() {
    reload.disabled = all.disabled = loading || individual > 0;
    list.inert = loading;
  }
  function row(account) {
    const tr = document.createElement('tr');
    const action = textNode('button','查询额度');
    action.className = 'secondary-button';
    action.type = 'button';
    const cell = document.createElement('td');
    cell.append(action);
    function render(value) {
      const name = textNode('th',value.label);
      name.scope = 'row';
      tr.replaceChildren(name);
      for (const item of [...facts(value),statusText[value.status] || '未知']) tr.append(textNode('td',item));
      tr.append(cell);
      action.disabled = value.status === 'NOT_CONFIGURED';
      action.textContent = '查询额度';
    }
    async function refresh() {
      action.disabled = true;
      action.textContent = '查询中…';
      try {
        const fresh = await request(adminApi+'/'+encodeURIComponent(account.id)+'/refresh',{method:'POST',body:{},signal});
        if (!signal.aborted) {
          render(fresh);
          if (!loading) notice.textContent = account.label+' · '+(statusText[fresh.status] || '未知');
        }
        return fresh.status === 'OK';
      } catch (e) {
        if (!signal.aborted) {
          if (e.status === 404) tr.remove();
          else render({...account,status:'UPSTREAM_UNAVAILABLE',dailyBudgetUsd:null,dailyUsedUsd:null,
            dailyRemainingUsd:null,resetsAt:null,checkedAt:null});
          if (!loading) notice.textContent = e.status === 404 ? '此账户的授权已撤销。' : e.message;
        }
        return false;
      }
    }
    action.onclick = async () => {
      individual++;
      setControls();
      try { await refresh(); }
      finally { individual--; setControls(); }
    };
    render(account);
    return {tr,refresh,configured:account.status !== 'NOT_CONFIGURED'};
  }
  async function load(refreshAll = false) {
    loading = true;
    setControls();
    notice.textContent = '正在读取账户列表…';
    try {
      const accounts = await request(adminApi,{signal});
      if (signal.aborted) return;
      const rows = accounts.map(row);
      list.replaceChildren(...rows.map(entry => entry.tr));
      notice.textContent = '';
      if (refreshAll) {
        const enabled = rows.filter(entry => entry.configured);
        let success = 0, checked = 0;
        for (const entry of enabled) {
          if (signal.aborted) return;
          notice.textContent = '正在查询额度（'+(++checked)+' / '+enabled.length+'）…';
          if (await entry.refresh()) success++;
        }
        if (!signal.aborted) notice.textContent = enabled.length
          ? '查询完成，'+success+' 个账户已更新，'+(enabled.length-success)+' 个账户未取得额度。'
          : '暂无可查询的账户。';
      }
    } catch (e) { if (!signal.aborted) notice.textContent = e.message; }
    finally { loading = false; setControls(); }
  }
  reload.onclick = () => load();
  all.onclick = () => load(true);
  load();
}

export function mountMyQuota(panel, request, signal) {
  const content = document.createElement('div');
  const message = textNode('p','正在读取授权状态…');
  message.className = 'notice';
  message.setAttribute('role','status');
  panel.replaceChildren(content,message);
  async function update(path,options,success) {
    content.inert = true;
    try {
      const account = await request(path,{...options,signal});
      if (signal.aborted) return;
      render(account);
      message.textContent = success || '';
    } catch (e) { if (!signal.aborted) message.textContent = e.message; }
    finally { content.inert = false; }
  }
  function render(account) {
    if (!account.bound) {
      content.innerHTML = `
        <form class="desk-form" method="post" autocomplete="off">
          <label class="field">OpenAlex API Key<input name="apiKey" type="password" required maxlength="2048" autocomplete="off" spellcheck="false"></label>
          <label><input name="consent" type="checkbox" required> 我授权平台保存此密钥，供本人和管理员查询此账户的额度。密钥仅用于额度查询，我可随时撤销授权。</label>
          <button class="primary-button" type="submit">绑定并授权</button>
        </form>`;
      const form = content.querySelector('form');
      form.onsubmit = event => {
        event.preventDefault();
        const body = {apiKey:form.elements.apiKey.value.trim(),consent:form.elements.consent.checked};
        form.elements.apiKey.value = '';
        message.textContent = '正在验证额度并绑定…';
        update(personalApi,{method:'PUT',body},'已绑定并授权管理员查询。');
      };
      return;
    }
    content.innerHTML = `
      <p>已授权管理员查询本账户的 OpenAlex 额度。撤销后将删除保存的密钥和额度记录。</p>
      <dl class="quota-facts"></dl>
      <div class="action-bar"><button class="secondary-button" type="button" data-refresh>查询额度</button>
      <button class="secondary-button" type="button" data-revoke>撤销授权</button></div>`;
    const values = facts(account);
    const dl = content.querySelector('dl');
    [...columns,'状态'].forEach((name,i) => dl.append(textNode('dt',name),
      textNode('dd',i<values.length ? values[i] : statusText[account.status] || '未知')));
    content.querySelector('[data-refresh]').onclick = () => {
      message.textContent = '正在查询额度…';
      update(personalApi+'/refresh',{method:'POST',body:{}});
    };
    content.querySelector('[data-revoke]').onclick = () => update(personalApi,{method:'DELETE',body:{}},'已撤销授权。');
  }
  update(personalApi,{method:'GET'});
}
