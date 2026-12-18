import {original,node, field, button, form, controls, facts, disclosure, link, params, identifier as id} from './ui.js';
import {listView, open, post, json, recordFinder, uniqueRequest, reasonField, evidenceField} from './admin-list.js';
import {mountMerge} from './admin-governance.js';

export function mountInstitutions(host,view,page) {
  const catalog = node('section'), edit = node('section'), merge = node('section'), fields = node('section'), tree = node('section');
  if(page==='institution-new') {
    host.append(edit);
    return institutionForm(edit,view,null,async updated=>{
      edit.querySelector('form').reset();
      edit.querySelector('[data-receipt]')?.remove();
      const receipt=node('div',null,'admin-receipt');receipt.dataset.receipt='';
      receipt.append(node('p','机构已登记。'),facts([['机构编号',updated.id||updated.institutionId],['正式名称',updated.name]]),link('返回机构目录','#admin/institutions'));
      edit.append(receipt);receipt.scrollIntoView({block:'nearest'});
    });
  }
  if(page==='institution-merge') { host.append(merge);return mountMerge(merge,view,'institution'); }
  if(page==='fields') { host.append(fields);return mountScholarFields(fields,view); }
  if(page==='taxonomy') { host.append(tree);return mountTaxonomy(tree,view); }
  const structure=link('管理机构层级与审核权限','relations.html?view=desk&back=admin#unit-management');
  host.append(controls(structure),catalog);
  const load = listView(catalog,view,'/api/institutions',{
    filters:[field('机构名称、别名或编号','q'),field('状态','state',{options:{all:'全部',active:'使用中',disabled:'已停用'}})],
    meta:row=>[row.id,row.state==='DISABLED'?'已停用':'使用中'],
    async show(out,row,reload) {
      const institution = await view.api('/api/institutions/' + id(row.id));
      const path = '/api/admin/institutions/' + id(institution.id);
      const publicPage=link('打开公开机构资料','directory.html?' + params({view:'institution',id:institution.id}));
      publicPage.target='_blank';publicPage.rel='noopener';
      out.append(original(node('h3',institution.name)),facts([['机构编号',institution.id],['状态',institution.state==='DISABLED'?'已停用':'使用中'],['目录版本',institution.revision]]),
        disclosure('现行登记及重复候选',json(institution)),publicPage);
      const history = node('div');
      out.append(button('查看历史',open(view,async () => {
        const log=await view.api(path+'/history');
        history.replaceChildren();
        if(!log.events.length&&!log.profiles.length) history.append(node('p','暂无变更记录。'));
        for(const event of log.events) history.append(facts([['操作时间',new Date(event.createdAt).toLocaleString()],['操作依据',event.reason]]));
        history.append(disclosure('查看完整记录',json(log)));
      })),history,node('h3','编辑机构资料'));
      institutionForm(out,view,institution,async updated => {
        out.replaceChildren(node('p','机构资料已保存。'),facts([['机构编号',institution.id],['正式名称',updated.name||institution.name]]));
        await reload();
      });
      const identify = uniqueRequest();
      out.append(node('h3','变更机构状态'),form([
        field('变更理由','reason',reasonField),field('证据网址','evidenceUrl',evidenceField),
        field('确认变更所选机构的使用状态','confirmed',{type:'checkbox',required:true})
      ],institution.state === 'DISABLED' ? '启用机构' : '停用机构',async data => {
        const {confirmed,...payload} = Object.fromEntries(data);
        await post(view,path + '/state',identify({...payload,version:institution.version,enabled:institution.state === 'DISABLED'}));
        out.replaceChildren(node('p','机构状态已更新。'));
        await reload();
      },view.status));
    }
  });
  return load();
}

function institutionForm(host,view,institution,done) {
  const identify = uniqueRequest();
  const details = {
    name:'正式名称',englishName:'英文名称',country:'国家或地区',website:'机构官网',emailDomain:'邮箱域名',rorId:'ROR'
  };
  const fields = Object.entries(details).map(([key,label]) => field(label,key,{
    value:institution?.[key],required:['name','country','website'].includes(key),type:key==='website'?'url':'text'
  }));
  if (!institution) fields.unshift(field('指定机构编号（可空）','id',{maxLength:80}));
  host.append(form([...fields,field('录入或修订依据','reason',reasonField),field('独立证据网址','evidenceUrl',evidenceField),
    field('已核对名称、域名和 ROR 的重复候选','confirmed',{type:'checkbox',required:true})
  ],institution?'保存机构资料':'登记机构',async data => {
    const {id:requested,reason,evidenceUrl,confirmed,...profile} = Object.fromEntries(data);
    const payload = {details:{...profile,reason},reason,evidenceUrl,duplicatesReviewed:Boolean(confirmed)};
    const endpoint = institution ? '/api/admin/institutions/' + id(institution.id) + '/edit' : '/api/admin/institution-register';
    const update = await post(view,endpoint,identify(institution ? {...payload,version:institution.version} : {...payload,id:requested || null}));
    if (!view.signal.aborted) await done(update);
  },view.status));
}

function mountScholarFields(host,view) {
  const result = node('div');
  const lookup=form([field('学者编号','id',{required:true,maxLength:80})],'读取学者的登记领域',async values => {
    const scholar = values.get('id').trim();
    result.replaceChildren();
    const current = await view.api('/api/scholars/' + id(scholar) + '/fields');
    if(view.signal.aborted||lookup.elements.namedItem('id').value.trim()!==scholar) return;
    const identify = uniqueRequest();
    result.replaceChildren(facts([['学者编号',scholar],['目录版本',current.revision],['登记来源',current.sourceName]]),form([
      field('登记领域（每行一项）','fields',{value:current.fields.join('\n'),type:'textarea'}),
      field('来源名称','sourceName',{value:current.sourceName,required:true,maxLength:200}),
      field('来源网址','sourceUrl',{...evidenceField,value:current.sourceUrl}),
      field('登记理由','reason',reasonField)
    ],'发布研究领域',async data => {
      const input = Object.fromEntries(data);
      input.fields = input.fields.split(/\r?\n/).map(line => line.trim()).filter(Boolean);
      await post(view,'/api/admin/scholars/' + id(scholar) + '/fields',identify({...input,baseRevision:current.revision}));
      result.replaceChildren(node('p','研究领域已发布。'));
    },view.status));
  },view.status);
  lookup.oninput=()=>result.replaceChildren();
  host.append(recordFinder(view,'scholar',lookup,[['id','选择学者']]),lookup,result);
}

function mountTaxonomy(host,view) {
  const result = node('div');
  const lookup=form([field('参考目录版本（留空读取最新版）','revision',{type:'number'})],'读取领域分类树',async data => {
    const [latest,selected] = await Promise.all([
      view.api('/api/fields/tree'),data.get('revision') ? view.api('/api/fields/tree?' + params({revision:data.get('revision')})) : null
    ]);
    if(view.signal.aborted||lookup.elements.revision.value!==data.get('revision')) return;
    const tree = selected || latest;
    const rows = node('div',null,'migration-stack');
    function add(item = {}) {
      const row = node('div',null,'form-grid taxonomy-row');
      row.append(field('领域名称','name',{value:item.name,required:true,maxLength:100}),
        field('父领域（根节点留空）','parent',{value:item.parent,maxLength:100}),
        button('移除此节点',() => row.remove()));
      rows.append(row);
    }
    for (const item of tree.nodes) add(item);
    const editor = form([
      field('分类来源','sourceName',{value:tree.sourceName,required:true,maxLength:200}),
      field('来源网址','sourceUrl',{...evidenceField,value:tree.sourceUrl}),
      field('发布依据','reason',reasonField),
      field('确认替换完整分类树','confirmed',{type:'checkbox',required:true})
    ],'发布分类树',async (values, element) => {
      const nodes = [...rows.children].map(row => ({
        name:row.querySelector('[name=name]').value.trim(),
        parent:row.querySelector('[name=parent]').value.trim() || null
      }));
      const resultData = await post(view,'/api/admin/fields/tree',{
        baseRevision:latest.catalogRevision,sourceName:values.get('sourceName'),sourceUrl:values.get('sourceUrl'),reason:values.get('reason'),nodes
      });
      result.replaceChildren(node('p','分类树已发布，分类版本 ' + resultData.taxonomyRevision + '。'));
    },view.status);
    editor.prepend(rows,button('添加节点',() => { add();rows.lastElementChild.querySelector('input').focus(); }));
    result.replaceChildren(facts([['参考目录版本',tree.catalogRevision],['参考分类版本',tree.taxonomyRevision],['发布基准目录版本',latest.catalogRevision]]),editor);
  },view.status);
  lookup.oninput=()=>result.replaceChildren();
  host.append(lookup,result);
}

export function mountMatches(host,view,page) {
  const sources = node('section'), reviews = node('section');
  const endpoint = '/api/admin/matches';
  const kind = {PERSON:'人物署名',INSTITUTION:'署名机构'};
  host.append(page==='sources'?sources:reviews);
  const loadSources = listView(sources,view,endpoint + '/sources?quick=true',{
    empty:'暂无可复核的署名，可更换类型或调整成果编号。',
    filters:[field('复核类型','kind',{options:kind}),field('限定成果编号','workId')],
    rowLabel:(row,scope) => (scope.kind==='INSTITUTION'?row.rawAffiliations?.join('、'):row.name) + ' · ' + row.title,
    async show(out,row,reload,scope) {
      const institution=scope.kind==='INSTITUTION';
      const aliases=institution?row.unmatchedAffiliations:[row.name];
      out.append(original(node('h3',row.title)),facts([['成果编号',row.workId],['复核类型',kind[scope.kind]],['人物署名',row.name],['署名机构',row.rawAffiliations]]),
        disclosure('原始署名、机构及现有匹配',json(row)));
      if (!aliases?.length) {
        out.append(node('p','该署名已完成匹配。如需更正，请修订成果题录。'),link('按编号修订','#admin/changes'));
        return;
      }
      const method = node('div');
      const aliasField=field('原文姓名或机构','alias',{required:true,options:Object.fromEntries(aliases.map(text=>[text,text]))});
      original(aliasField.lastElementChild);
      aliasField.onchange=()=>method.replaceChildren();
      out.append(form([
        aliasField,
        field('候选姓名或编号','q',{maxLength:2000})
      ],'查询匹配候选',async values => {
        const search = {...Object.fromEntries(values),kind:scope.kind,dataset:row.simulated?'demo':'real'};
        const matches = node('div');
        method.replaceChildren(matches);
        const showMatches = listView(matches,view,endpoint + '/candidates?' + params(search),{
          rowLabel:target => target.name + ' · ' + target.id,
          async show(candidate,target) {
            candidate.append(facts([['原文姓名或机构',search.alias],['候选姓名或编号',target.name],['编号',target.id]]),disclosure('查看完整记录',json(target)),form([field('匹配依据','reason',reasonField),field('证据网址','evidenceUrl',evidenceField)],'创建复核',async decision => {
              if(aliasField.lastElementChild.value!==search.alias) throw Error('请重新查询匹配候选。');
              await post(view,endpoint,{kind:search.kind,workId:row.workId,position:row.position,targetId:target.id,
                baseRevision:row.baseRevision,aliasText:search.alias,...Object.fromEntries(decision)});
              candidate.replaceChildren(node('p','复核提案已创建。'));
              candidate.append(link('查看复核队列','#admin/matches'));
            },view.status));
          }
        });
        await showMatches();
      },view.status),method);
    }
  });
  const loadReviews = listView(reviews,view,endpoint,{
    empty:'暂无符合条件的复核提案。',
    filters:[field('类型','kind',{options:{'':'全部',...kind}}),field('状态','state',{options:{OPEN:'待复核',ADOPTED:'已采纳',KEPT:'保留未匹配',REJECTED:'已驳回'}})],
    rowLabel:row => [row.aliasText||row.id,row.title].filter(Boolean).join(' · '),
    async show(out,row,reload) {
      const path = endpoint + '/' + id(row.id);
      const review = await view.api(path);
      out.append(node('h3','复核依据'),facts([['复核类型',kind[review.kind]],['原文姓名或机构',review.aliasText],
        ['候选姓名或编号',review.currentTarget?.name],['成果题名',review.currentWork?.title],['核验依据',review.reason],['证据网址',review.evidenceUrl]]),
        disclosure('查看完整记录',json(review)));
      if (review.state !== 'OPEN') return;
      out.append(form([
        field('裁决','action',{required:true,options:{'':'请选择',ADOPT:'采纳并确认别名',KEEP:'保留未匹配',REJECT:'驳回候选',REFRESH:'核对并刷新提案'}}),
        field('核验依据','reason',reasonField)
      ],'提交复核',async values => {
        const input = Object.fromEntries(values);
        await post(view,input.action === 'REFRESH' ? path + '/refresh' : path,input.action === 'REFRESH'
          ? {version:review.version,baseRevision:review.currentRevision,reason:input.reason}
          : {...input,version:review.version});
        out.replaceChildren(node('p','复核已保存。'));
        await reload();
      },view.status));
    }
  });
  return page==='sources'?loadSources():loadReviews();
}
