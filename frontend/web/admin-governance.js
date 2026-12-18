import {node, field, button, form, facts, disclosure, link, params, identifier as id} from './ui.js';
import {listView, open, post, json, stateName, recordFinder, uniqueRequest, reasonField, evidenceField} from './admin-list.js';
import {correctionForm} from './special-claims.js';

function compareRecords(left,right,columns) {
  const grid=node('div',null,'record-comparison');
  grid.style.setProperty('--comparison-rows',String(columns[0].length*2+1));
  for(const [title,rows] of [[left,columns[0]],[right,columns[1]]]){
    const section=node('section');
    section.append(node('h4',title),facts(rows));
    grid.append(section);
  }
  const pairs=[...grid.querySelectorAll('dl')].map(dl=>dl.querySelectorAll('dd'));
  pairs[0].forEach((cell,index)=>{
    const other=pairs[1][index];
    if(other && other.textContent!==cell.textContent){
      cell.classList.add('value-changed');other.classList.add('value-changed');
    }
  });
  return grid;
}

function workFacts(work) {
  return [['成果题名',work.title],['发表日期',work.date],['DOI',work.doi||'—'],
    ['来源',work.venue||'—'],['署名',work.contributors?.map(person=>person.name)],
    ['引用量',work.citationCount],['摘要',work.abstractText||'—']];
}

export function mountGovernance(host, view, page) {
  const lifecycle = node('section');
  const changes = node('section');
  const quality = node('section');
  const merge = node('section');
  if(page==='quality') {
    return view.api('/api/admin/quality?size=1').then(data=>{
      host.append(link('查看待裁决冲突','#admin/conflicts'),facts([['成果总数',data.catalogTotal],['待裁决冲突',data.openConflicts],['未分类成果',data.unclassified],
        ['机构待匹配',data.institutionUnmatched],['有来源成果',data.withSource],['失败采集',data.failedCrawls]]),link('查看采集任务','#admin/crawl'));
    });
  }
  const loadQuality = listView(quality,view,'/api/admin/quality/conflicts',{
    rowsKey:'conflicts',
    rowLabel:row => row.title + ' · ' + row.sourceName,
    filters:[field('冲突范围','openOnly',{options:{true:'仅待裁决',false:'全部记录'}})],
    metrics:[['待裁决冲突','openConflicts']],
    async show(out,row,reload) {
      const endpoint = '/api/admin/quality/conflicts/' + id(row.id);
      const conflict = await view.api(endpoint);
      out.append(node('h3','冲突双方与核验依据'),
        facts([['来源',conflict.source.sourceName],['来源网址',conflict.source.sourceUrl],['操作依据',conflict.resolutionReason]]),
        compareRecords('当前公开题录','来源提案',[workFacts(conflict.current),workFacts(conflict.candidate)]),
        disclosure('查看完整记录',json(conflict)));
      if (conflict.state !== 'OPEN') return;
      out.append(form([
        field('裁决','action',{options:{'':'请选择',ADOPT:'采纳来源提案',KEEP:'保留当前公开记录',REJECT:'驳回提案'},required:true}),
        field('核验依据','reason',reasonField),
        field('锁定规范题录','locked',{type:'checkbox',value:conflict.locked})
      ],'提交裁决',async data => {
        await post(view,endpoint,{version:conflict.version,baseRevision:conflict.currentRevision,
          action:data.get('action'),reason:data.get('reason'),locked:data.has('locked')});
        out.replaceChildren(node('p','裁决已保存。'));
        await reload();
      },view.status));
    }
  });
  const loadLifecycle = listView(lifecycle,view,'/api/admin/lifecycle',{
    filters:[field('题名或成果编号','q'),field('生命周期','state',{options:{'':'全部',ACTIVE:'有效',RETRACTED:'撤稿或失效',DELETED:'已软删除'}})],
    async show(out,row,reload) {
      out.append(node('h3',row.title),facts([['成果编号',row.id],['状态',stateName(row.lifecycleState)],['题录修订',row.revision]]));
      const editor=node('div');
      if (row.lifecycleState !== 'DELETED') {
        const toggle=button('修订与人工锁定',open(view,async()=>{
          if(editor.childElementCount){
            editor.replaceChildren();toggle.textContent='修订与人工锁定';return;
          }
          toggle.disabled=true;
          try{
            await workTools(editor,view,row.id);
            toggle.textContent='收起题录编辑';
            editor.scrollIntoView({block:'start'});
          } finally {toggle.disabled=false;}
        }));
        out.append(toggle,editor);
      }
      const endpoint = '/api/admin/works/' + id(row.id) + '/lifecycle';
      const history = await view.api(endpoint);
      const events=node('div');
      if(!history.length) events.append(node('p','暂无变更记录。'));
      for (const entry of history) events.append(facts([['操作时间',new Date(entry.createdAt).toLocaleString()],['操作人',entry.actorName],
        ['变更前',stateName(entry.beforeState)],['变更后',stateName(entry.afterState)],['操作依据',entry.reason],['证据网址',entry.evidenceUrl]]));
      out.append(disclosure('查看状态变更记录',events),node('h3','变更成果状态'));
      const options = row.lifecycleState === 'DELETED' ? {RESTORE:'恢复软删除成果'}
        : row.lifecycleState === 'RETRACTED' ? {REINSTATE:'解除失效标记',DELETE:'软删除'}
        : {RETRACT:'标记撤稿或失效',DELETE:'软删除'};
      const identify = uniqueRequest();
      const changeState=form([
        field('状态操作','action',{options:{'':'请选择',...options},required:true}),field('核验依据','reason',reasonField),
        field('证据网址','evidenceUrl',evidenceField),field('确认变更上述成果状态','confirmed',{type:'checkbox',required:true})
      ],'发布状态变更',async values => {
        const {confirmed,...payload} = Object.fromEntries(values);
        await post(view,endpoint,identify({...payload,baseRevision:row.revision}));
        out.replaceChildren(node('p','成果状态已发布。'));
        await reload();
      },view.status);
      changeState.elements.action.onchange=()=>{ changeState.elements.confirmed.checked=false; };
      out.append(changeState);
    }
  });
  if(page==='changes') {
    const work = node('div');
    const lookup=form([field('成果编号','id',{required:true,maxLength:80})],'读取规范题录',async data=>{
      const current=node('div');
      work.replaceChildren(current);
      await workTools(current,view,data.get('id').trim());
    },view.status);
    lookup.oninput=()=>work.replaceChildren();
    changes.append(recordFinder(view,'work',lookup,[['id','选择成果']]),lookup,work);
    host.append(changes);
  } else if(page==='merge') {
    host.append(merge);
    mountMerge(merge,view,'work');
  } else if(page==='conflicts') {
    host.append(quality);
    return loadQuality();
  } else {
    host.append(lifecycle);
    return loadLifecycle();
  }
}

async function workTools(host, view, workId) {
  const base = '/api/admin/works/' + id(workId);
  const current = await view.api('/api/works/' + id(workId) + '/correction-template');
  const details = node('section',null,'migration-stack');
  details.append(node('h3',current.work.title),facts([['编号',workId],['基准版本',current.baseRevision],['人工锁定',current.locked?'已锁定':'未锁定']]));
  const history = node('div');
  const editor = node('div');
  details.append(button('查看公开修订历史',open(view,async () => {
    const entries=await view.api(base+'/changes');
    history.replaceChildren();
    if(!entries.length) history.append(node('p','暂无变更记录。'));
    for(const entry of entries) history.append(facts([['目录版本',entry.publishedRevision],['操作依据',entry.reason],['证据网址',entry.evidenceUrl]]));
    if(entries.length) history.append(disclosure('查看完整记录',json(entries)));
  })),history);
  details.append(form([field('锁定操作的理由','reason',reasonField)],current.locked?'解除人工锁定':'人工锁定',async values => {
    await post(view,base + '/lock',{baseRevision:current.baseRevision,locked:!current.locked,reason:values.get('reason')});
    await workTools(host,view,workId);
    view.status.textContent = '锁定状态已更新。';
  },view.status));
  const compose = await correctionForm(editor,null,view.api,workId,message => {view.status.textContent = message;});
  const send = form([field('修订后锁定规范题录','locked',{type:'checkbox',value:current.locked})],'立即发布题录修订',async values => {
    const change = compose();
    await post(view,base + '/revision',{baseRevision:change.baseRevision,work:change.proposal,
      reason:change.evidence,evidenceUrl:change.evidenceUrl,locked:values.has('locked')});
    await workTools(host,view,workId);
    view.status.textContent = '新题录版本已发布。';
  },view.status);
  send.prepend(editor);
  send.querySelector('button[type=submit]').before(node('p','发布后将直接更新公开题录，请先核对修改内容。','admin-caution'));
  details.append(send);
  if (!view.signal.aborted) {
    const previous = host.querySelector(':scope > [data-work-tools]');
    details.dataset.workTools = '';
    if (previous) previous.replaceWith(details);
    else host.append(details);
  }
}

export function mountMerge(host, view, kind) {
  const institutions = kind === 'institution';
  const endpoint = '/api/admin/' + kind + '-merges';
  const result = node('div',null,'migration-stack');
  const term = institutions ? '机构' : '成果';
  const lookup=form([
    field('待归并' + term + '编号','source',{required:true,maxLength:80}),
    field('保留' + term + '编号','target',{required:true,maxLength:80})
  ],'读取双方与影响范围',async (data, previewForm) => {
    result.replaceChildren();
    const original = Object.fromEntries(data);
    if(original.source.trim()===original.target.trim()) throw Error('请选择两条不同的记录。');
    const preview = await view.api(endpoint + '/preview?' + params(original));
    if (view.signal.aborted || previewForm.elements.source.value !== original.source || previewForm.elements.target.value !== original.target) return;
    const identify = uniqueRequest();
    const base = institutions ? {sourceId:original.source,targetId:original.target,sourceVersion:preview.source.version,
      targetVersion:preview.target.version,duplicateConfirmed:true}
      : {sourceId:preview.sourceId,targetId:preview.targetId,sourceRevision:preview.sourceRevision,targetRevision:preview.targetRevision};
    const profiles=['source','target'].map(key=>institutions
      ? [['机构编号',preview[key].id],['正式名称',preview[key].name],['机构官网',preview[key].website||'—'],['ROR',preview[key].rorId||'—']]
      : [['成果编号',preview[key+'Id']],['已关联用户数',preview[key+'Bindings']],...workFacts(preview[key])]);
    result.append(node('h3','核对合并影响'),compareRecords('将被合并','合并后保留',profiles),
      node('p',institutions?'请确认两条记录属于同一机构。不同院系或上下级机构不应合并。':'只可合并类型和数据目录相同的重复成果。此操作无法在此页面撤销。','admin-caution'),
      disclosure('查看完整记录',json(preview)),form([
      field('归并理由','reason',reasonField),field('证据网址','evidenceUrl',evidenceField),
      field('确认两条记录重复并保留所选目标','confirmed',{type:'checkbox',required:true})
    ],'提交归并',async values => {
      if (previewForm.elements.source.value !== original.source || previewForm.elements.target.value !== original.target)
        throw new Error('编号已改变，请重新读取双方。');
      const {confirmed,...input} = Object.fromEntries(values);
      const data = await post(view,endpoint,identify({...base,...input}));
      previewForm.reset();
      result.replaceChildren(node('p','归并已发布。'),facts([['合并后保留',original.target]]),
        link(institutions?'返回机构目录':'返回成果列表',institutions?'#admin/institutions':'#admin/works'),disclosure('查看完整记录',json(data)));
    },view.status));
  },view.status);
  lookup.oninput=()=>result.replaceChildren();
  host.append(recordFinder(view,kind,lookup,[['source','选为待合并项'],['target','选为保留项']]),lookup,result);
}

export function mountAuthorization(host,view) {
  const endpoint = '/api/admin/authorizations';
  const load = listView(host,view,endpoint,{
    filters:[field('账号、姓名或学者编号','q')],rowLabel:row => (row.displayName || row.username) + ' · ' + row.scholarName,
    async show(out,row,reload) {
      const path = endpoint + '/' + id(row.id);
      const result = await view.api(path);
      const portal = result.portal[0];
      out.append(node('h3',row.displayName || row.username),facts([['用户名',row.username],['学者姓名',portal?.name],['学者编号',portal?.scholarId],['已关联成果',result.outcomes.length]]),
        disclosure('授权与变更依据',json(result)));
      if (!portal) return;
      const options = {['portal:' + portal.bindingId]:'撤销门户管理权限 · ' + portal.name};
      for (const outcome of result.outcomes) options['outcome:' + outcome.bindingId] = '撤销成果关联 · ' + outcome.title;
      const identify = uniqueRequest();
      const revoke=form([
        field('授权对象','binding',{options:{'':'请选择',...options},required:true}),field('撤销理由','reason',reasonField),
        field('核验证据网址','evidenceUrl',evidenceField),field('确认撤销所选授权','confirmed',{type:'checkbox',required:true})
      ],'撤销授权',async data => {
        const [kind,binding] = data.get('binding').split(':');
        const outcome = kind==='outcome' ? result.outcomes.find(item => String(item.bindingId) === binding) : null;
        await post(view,path,identify({
          action:kind === 'portal' ? 'UNBIND_PORTAL' : 'REVOKE_OUTCOME',bindingId:Number(binding),
          annotationVersion:outcome?.annotationVersion ?? null,reason:data.get('reason'),evidenceUrl:data.get('evidenceUrl')
        }));
        out.replaceChildren(node('p','授权已更新。'));
        await reload();
      },view.status);
      revoke.elements.binding.onchange=()=>{ revoke.elements.confirmed.checked=false; };
      out.append(node('p','撤销门户管理权限会同时解除该门户下的成果关联。仅需解除单项关联时，请选择具体成果。','admin-caution'),revoke);
    }
  });
  return load();
}
