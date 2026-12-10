import {node, link, field, facts, form, disclosure, params, identifier as id} from './ui.js';

export function mountProfile(host, {api, status, signal, user, refreshUser}) {
  const attached = user.scholarId ? link('查看我的公开门户','directory.html?' + params({view:'scholar',id:user.scholarId})) : null;
  if (attached) host.append(attached);
  let version = user.profileVersion;
  const websites = (user.websites || []).map(site => site.label + ' | ' + site.url).join('\n');
  host.append(form([
    field('显示名称','displayName',{value:user.displayName,required:true,maxLength:80}),
    field('ORCID','orcid',{value:user.orcid,maxLength:80}),
    field('个人简介','aboutMe',{type:'textarea',value:user.aboutMe,maxLength:4000}),
    field('个人网址（每行按「名称 | 网址」填写）','websites',{type:'textarea',value:websites,maxLength:12000})
  ],'保存个人资料',async values => {
    const payload = Object.fromEntries(values);
    payload.websites = payload.websites.split(/\r?\n/).filter(line => line.trim()).map(line => {
      const split = line.indexOf('|');
      if (split < 1 || !line.slice(split+1).trim()) throw new Error('请为每个网址填写名称和地址。');
      return {label:line.slice(0,split).trim(),url:line.slice(split+1).trim()};
    });
    const updated = await api('/api/me/profile',{method:'POST',body:{...payload,version}});
    if (signal.aborted) return;
    version = updated.profileVersion;
    await refreshUser();
    if (!signal.aborted) status.textContent = '个人资料已保存。';
  },status));
}

export async function mountOutcomes(host, {api,status,signal,user}) {
  const paths = [
    ['已确认成果','/api/me/outcomes'],
    ['失效成果','/api/me/outcomes/inactive'],
    ['撤销关联档案','/api/me/outcome-archives'],
    ['成果归并档案','/api/me/outcome-merge-archives']
  ];
  if (user.role !== 'RESEARCHER') paths.shift();
  const grouped = await Promise.allSettled(paths.map(([, path]) => api(path)));
  if (signal.aborted) return;
  for (const [index,[title,path]] of paths.entries()) {
    const section = node('section',null,'migration-stack');
    section.append(node('h3',title));
    const response = grouped[index];
    if (response.status === 'rejected') section.append(node('p',response.reason.message));
    else if (!response.value.length) section.append(node('p','暂无成果。'));
    else for (const work of response.value) {
      const record = node('div');
      record.append(facts([['编号',work.id || work.workId],['状态',work.lifecycleState || work.reason],['私有标签',work.personalTags],['说明',work.personalNote],['顺序',work.displayOrder]]));
      if (path === '/api/me/outcomes') {
        record.append(link('查看成果','./?' + params({work:work.id,dataset:work.simulated ? 'demo' : 'real'})));
        let version = work.annotationVersion;
        record.append(form([
          field('私有标签','tags',{value:work.personalTags,maxLength:500}),
          field('私有说明','note',{type:'textarea',value:work.personalNote,maxLength:4000}),
          field('展示顺序','displayOrder',{type:'number',value:work.displayOrder,required:true})
        ],'保存成果说明',async values => {
          const displayOrder = Number(values.get('displayOrder'));
          if (!Number.isInteger(displayOrder) || displayOrder < 0 || displayOrder > 100000) throw new Error('展示顺序须为 0 至 100000 的整数。');
          const updated = await api(path + '/' + id(work.id) + '/annotation',{method:'POST',body:{
            bindingId:work.bindingId, version, tags:values.get('tags'), note:values.get('note'), displayOrder
          }});
          if (signal.aborted) return;
          version = updated?.annotationVersion ?? version + 1;
          status.textContent = '成果说明已保存。';
        },status));
      }
      section.append(disclosure(work.title || work.workTitle || work.workId || work.id,record));
    }
    host.append(section);
  }
}
