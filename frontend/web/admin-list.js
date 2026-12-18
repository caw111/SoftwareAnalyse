import {deskIcon} from './personal.js';
import {original,literal,disclosure,field,node, button, form, facts, paging, controls, params} from './ui.js';

export const reasonField = {type:'textarea', required:true, maxLength:2000};
export const evidenceField = {type:'url', required:true, maxLength:2048};

export function json(data) {
  return original(node('pre',JSON.stringify(data,(key,value)=>['requestKey','requestHash'].includes(key)?undefined:value,2)));
}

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

const stateLabels = {
  ACTIVE:'有效', DISABLED:'已停用', RETRACTED:'撤稿或失效', DELETED:'已软删除', OPEN:'待处理',
  REJECTED:'已驳回', ADOPTED:'已采纳', KEPT:'保留未匹配', RESOLVED:'已处理', KEPT_CURRENT:'保留当前公开记录',
  PENDING:'待处理', RUNNING:'进行中', SUCCESS:'已完成', FAILED:'失败', STOPPED:'已停止', RETRYING:'正在重试',
  APPROVED:'已通过', NEED_MORE_INFO:'待补充', UNDER_REVIEW:'审核中', PENDING_REVIEW:'待审核',
  DRAFT:'草稿', WITHDRAWN:'已撤回', NO_DATA:'暂无数据', QUEUED:'排队中'
};
export const stateName=value=>stateLabels[value]||value;

export function listView(host,view,endpoint,options={}) {
  const {filters=[],rowLabel=row=>row.title||row.name||row.id||row.targetLabel,show,rowsKey='items',metrics=[]}=options;
  const results=node('div',null,'migration-stack queue-results');
  const details=node('div',null,'migration-stack queue-detail');
  const listPanel=node('div');
  const notice=node('p',null,'admin-note');
  notice.setAttribute('role','status');
  details.hidden=true;
  let scope={},snapshot,generation=0,currentPage=0,search,selection;
  const refresh=button('刷新列表',()=>{ snapshot=undefined;load(currentPage); });
  if(filters.length) {
    search=form(filters,'查找',async values=>{
      scope=Object.fromEntries(values);
      snapshot=undefined;
      await load();
    },view.status);
    search.classList.add('queue-filter');
    const reset=button('重置',()=>{
      search.reset();
      scope=Object.fromEntries(new FormData(search));
      snapshot=undefined;
      load();
    });
    for (const option of search.querySelectorAll('option:checked')) option.defaultSelected=true;
    search.append(controls(search.querySelector('[type=submit]'),reset,refresh));
    scope=Object.fromEntries(new FormData(search));
    listPanel.append(search);
  } else listPanel.append(controls(refresh));
  listPanel.append(notice,results);
  host.append(listPanel,details);

  function closeDetail(){
    details.replaceChildren();
    details.hidden=true;
    listPanel.hidden=false;
    view.status.textContent='';
    (selection?.choice.isConnected?selection.choice:refresh).focus();
  }
  function showDetail(choice,row){
    const record=node('div',null,'queue-record');
    const back=button('返回结果列表',()=>{
      if(selection?.token===history.state?.adminRecord) history.back();
      else closeDetail();
    });
    listPanel.hidden=true;
    details.hidden=false;
    details.replaceChildren(back,record);
    back.focus({preventScroll:true});
    details.scrollIntoView({block:'start'});
    async function read(){
      view.status.textContent='';
      record.replaceChildren(node('span','正在读取数据…','admin-note'));
      const body=node('div',null,'migration-stack');
      try {
        await show(body,row,()=>load(currentPage),scope);
        if (!view.signal.aborted) record.replaceChildren(body);
      } catch(error){
        if (!view.signal.aborted) record.replaceChildren(node('p',error.message),button('重试',read));
      }
    }
    read();
  }
  // Opening a record is a history step. Keep filters and any sensitive terms in this view only.
  window.addEventListener('popstate',event=>{
    if(!selection||!host.isConnected||location.href!==selection.href) return;
    if(event.state?.adminRecord===selection.token){
      if (listPanel.hidden || !selection.choice.isConnected) return;
      showDetail(selection.choice,selection.row);
    } else if(!details.hidden) closeDetail();
  },{signal:view.signal});

  async function load(page=0) {
    const ticket=++generation;
    refresh.disabled=true;
    results.setAttribute('aria-busy','true');
    results.inert=true;
    notice.textContent='正在读取数据…';
    try {
      const data=await view.api(endpoint+(endpoint.includes('?')?'&':'?')+params({...scope,page,size:20,snapshot}));
      if (view.signal.aborted || ticket!==generation) return;
      snapshot=data.snapshot;
      const rows=data[rowsKey]||[];
      if(page>0&&!rows.length) return load(data.total==null?0:Math.max(0,Math.min(page-1,Math.ceil(data.total/data.size)-1)));
      currentPage=page;
      const list=node('div',null,'queue-rows');
      for (const row of rows){
        const item=node('article');
        const label=rowLabel(row,scope);
        const choice=button(label||'查看记录',()=>{
          const token=crypto.getRandomValues(new Uint32Array(3)).join('-');
          selection={choice,row,token,href:location.href};
          history.pushState({...history.state,adminRecord:token},'',location.href);
          showDetail(choice,row);
        });
        item.append(label&&[row.title,row.name,row.targetLabel].includes(label)?original(choice):choice);
        const meta=options.meta?.(row)??[stateName(row.state||row.lifecycleState),row.revision!=null?'R'+row.revision:''];
        const values=meta.filter(Boolean);
        if(values.length) {
          const info=node('p');
          values.forEach((text,index)=>{if(index) info.append(' · ');info.append(node('span',text));});
          item.append(info);
        }
        item.append(deskIcon('next'));
        list.append(item);
      }
      results.replaceChildren();
      if(metrics.length) results.append(facts(metrics.map(([label,key])=>[label,data[key]])));
      results.append(rows.length?list:node('p',options.empty||'暂无记录','queue-empty'));
      if(data.page>0||data.hasMore||data.total>data.size) results.append(paging(data,async next=>{
        await load(next);
        if(ticket+1===generation) notice.scrollIntoView({block:'start'});
      }));
      notice.replaceChildren();
      if(rows.length) notice.append(node('span',data.total==null?'本页记录':'查询结果'),' · ',literal((data.total??rows.length).toLocaleString()));
      if(data.windowEnd) results.append(node('p','已到浏览上限。请按成果编号查找其他署名。','admin-note'));
    } catch(error) {
      if(!view.signal.aborted&&ticket===generation) {
        results.replaceChildren();
        notice.replaceChildren(node('span',error.message),button('重试',()=>load(page)));
      }
    } finally {
      if(ticket===generation) {
        refresh.disabled=false;
        results.removeAttribute('aria-busy');
        results.inert=false;
      }
    }
  }
  return load;
}

// A picker fills the existing ID fields. Typing or selecting an ID invalidates any old preview.
export function recordFinder(view,kind,operation,fields) {
  const isScholar=kind==='scholar';
  const endpoint={work:'admin/lifecycle',institution:'institutions',scholar:'scholars'}[kind];
  const label={work:'按题名查找成果编号',institution:'按名称查找机构编号',scholar:'按姓名查找学者编号'}[kind];
  const panel=node('div',null,'record-finder');
  const term=field(isScholar?'姓名或学者编号':kind==='work'?'题名或成果编号':'机构名称、别名或编号','q',{type:'search',maxLength:100,required:true});
  const inputs=[term];
  if(isScholar) inputs.push(field('数据目录','dataset',{options:{real:'真实数据',demo:'演示数据'},value:new URLSearchParams(location.search).get('dataset')==='demo'?'demo':'real'}));
  const results=node('div',null,'finder-results');
  let scope,sequence=0;
  async function search(page) {
    const ticket=++sequence;
    const data=await view.api('/api/'+endpoint+'?'+params({...scope,page,size:8}));
    if(view.signal.aborted||ticket!==sequence) return;
    results.replaceChildren();
    for(const item of data.items) {
      const row=node('div');
      row.append(literal([item.title||item.name,item.year,item.id].filter(Boolean).join(' · ')));
      for(const [name,caption] of fields) row.append(button(caption,()=>{
        const input=operation.elements.namedItem(name);
        input.value=item.id;
        input.dispatchEvent(new Event('input',{bubbles:true}));
        input.focus();
        if(fields.length===1) panel.closest('details').open=false;
      }));
      results.append(row);
    }
    if(!data.items.length) results.append(node('p','暂无记录','queue-empty'));
    if(data.total>data.size) results.append(paging(data,next=>open(view,()=>search(next))()));
  }
  const lookup=form(inputs,'查找',async data=>{
    scope=Object.fromEntries(data);
    results.replaceChildren();
    await search(0);
  },view.status);
  lookup.classList.add('queue-filter');
  panel.append(lookup,results);
  return disclosure(label,panel);
}
