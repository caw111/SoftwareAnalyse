import {node, button, form, facts, paging, controls, params} from './ui.js';

export const reasonField = {type:'textarea', required:true, maxLength:2000};
export const evidenceField = {type:'url', required:true, maxLength:2048};

export function json(data) { return node('pre', JSON.stringify(data,null,2)); }

export function open(view, action) {
  return async () => {
    view.status.textContent = '';
    try { await action(); }
    catch (error) { if (!view.signal.aborted) view.status.textContent = error.message; }
  };
}

export function post(view, endpoint, body = {}) {
  return view.api(endpoint,{method:'POST',body});
}

// Keep the same idempotency key when a failed request is retried with unchanged inputs.
export function uniqueRequest() {
  let previous, key;
  return payload => {
    const signature = JSON.stringify(payload);
    if (signature !== previous) {
      previous = signature;
      const bytes = crypto.getRandomValues(new Uint8Array(16));
      key = Array.from(bytes, byte => byte.toString(16).padStart(2,'0')).join('');
    }
    return {...payload,requestKey:key};
  };
}

export function listView(host, view, endpoint, options = {}) {
  const {filters = [], rowLabel = row => row.title || row.name || row.id || row.targetLabel, show, rowsKey = 'items', metrics = []} = options;
  const results = node('div',null,'migration-stack');
  const details = node('div',null,'migration-stack');
  let scope = {}, snapshot, generation = 0;
  async function load(page = 0) {
    const ticket = ++generation;
    const data = await view.api(endpoint + (endpoint.includes('?') ? '&' : '?') + params({...scope,page,size:20,snapshot}));
    if (view.signal.aborted || ticket !== generation) return;
    snapshot = data.snapshot;
    const rows = data[rowsKey] || [];
    const list = node('div',null,'migration-stack');
    for (const row of rows) {
      const item = node('article');
      const selected = async () => {
        details.replaceChildren();
        if (show) await show(details,row,load);
        else details.append(json(row));
        if (details.children.length) details.scrollIntoView({block:'nearest'});
      };
      const label = rowLabel(row);
      item.append(button(label || '查看记录',open(view,selected)));
      if (row.state || row.lifecycleState || row.revision != null)
        item.append(node('p',[row.state || row.lifecycleState,row.revision != null ? 'R' + row.revision : ''].filter(Boolean).join(' · ')));
      list.append(item);
    }
    results.replaceChildren();
    if (metrics.length) results.append(facts(metrics.map(([label,key]) => [label,data[key]])));
    results.append(rows.length ? list : node('p','暂无记录。'), paging(data, page => open(view,() => load(page))()));
  }
  if (filters.length) host.append(form(filters,'查找',async values => {
    scope = Object.fromEntries(values);
    snapshot = undefined;
    details.replaceChildren();
    await load();
  },view.status));
  host.append(controls(button('刷新列表',open(view,() => {
    snapshot = undefined;
    details.replaceChildren();
    return load();
  }))),results,details);
  return load;
}
