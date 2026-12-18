// Exercises real writes only on a disposable loopback demo database with workers disabled.
const assert=require('node:assert/strict');
const {chromium}=require('playwright');

async function exercise(page,base) {
  page.setDefaultTimeout(12000);
  const errors=[];
  page.on('pageerror',error=>errors.push(error.message));
  page.on('response',res=>{if(res.status()>=400) errors.push([res.status(),new URL(res.url()).pathname]);});
  const tag='audit'+Date.now();
  const proof='https://example.org/verification/'+tag;
  const reason='后台浏览器测试，仅操作隔离数据';
  const by=(host,name)=>host.getByRole('button',{name,exact:true});
  const fill=(host,name,value)=>host.locator('[name="'+name+'"]').fill(value);
  const submit=async (host,name,endpoint)=>{
    const [response]=await Promise.all([
      page.waitForResponse(r=>r.request().method()==='POST'&&new URL(r.url()).pathname.endsWith(endpoint)),
      by(host,name).click()
    ]);
    const body=await response.json();
    assert.ok(response.ok(),name+' '+body.message);
    return body;
  };
  const route=async slug=>{
    await page.evaluate(key=>location.hash='admin/'+key,slug);
    const p=page.locator('.admin-panel[data-page="'+slug+'"]');
    await p.waitFor({state:'attached'});
    return p;
  };
  const screen=page.locator('.admin-panel');
  const api=async (path,body,token)=>{
    const response=await page.request.fetch(new URL('/api/'+path,base).href,{
      method:body?'POST':'GET',data:body,
      headers:{Authorization:'Bearer '+(token||await page.evaluate(()=>sessionStorage.getItem('academic-workspace-session')))}
    });
    const result=await response.json();
    assert.ok(response.ok(),path+' '+result.message);
    return result;
  };
  await page.goto(new URL('account.html?dataset=demo#admin',base).href);
  await page.fill('#login-name','admin');
  await page.fill('#login-password','DemoPass2026!');
  await page.locator('#login-form [type=submit]').click();
  await page.locator('#queue-heading').waitFor();

  const sample={type:'PAPER',title:'来源核对 '+tag,date:'2024',doi:'10.5555/'+tag,abstractText:'Test metadata',
    venue:'Test venue',citationCount:3,citationSource:'Fixture citations',oaStatus:'UNKNOWN',simulated:true,sourceKey:tag,sourceUrl:proof,
    contributors:[{name:'测试作者',role:'AUTHOR',rawAffiliations:['测试机构原文']}],institutionIds:[],fields:['弱匹配验收'],details:{},sourceUpdatedAt:100};
  await api('admin/imports',{requestKey:tag,sourceName:'Test '+tag,works:[sample]});
  const found=(await api('admin/lifecycle?q='+tag)).items[0];
  assert.equal(found.title,sample.title);
  const conflict=await api('admin/imports',{requestKey:tag+'b',sourceName:'Other '+tag,
    works:[{...sample,sourceKey:tag+'b',title:'另一来源 '+tag,sourceUrl:proof+'/other',sourceUpdatedAt:200}]});
  assert.equal(conflict.conflicts,1);

  const list=screen.locator('.queue-rows');
  const reject=async (host,endpoint)=>{
    await host.locator('[name=action]').selectOption('REJECT');
    await fill(host,'reason',reason);
    return submit(host,'提交复核',endpoint);
  };
  let p=await route('conflicts');
  await list.getByRole('button').filter({hasText:tag}).first().click();
  await p.locator('.record-comparison').waitFor();
  assert.equal(await p.locator('.record-comparison .value-changed').filter({hasText:tag}).count(),2);
  await p.locator('[name=action]').selectOption('KEEP');
  await fill(p,'reason',reason);
  await by(p,'提交裁决').click();
  await p.getByText('裁决已保存。').waitFor();
  await by(p,'返回结果列表').click();
  await p.locator('.queue-filter').waitFor();
  await p.locator('[name=openOnly]').selectOption('false');
  await by(p,'查找').click();
  await list.getByRole('button').filter({hasText:tag}).first().waitFor();
  console.log('PASS conflict review and closed records');

  p=await route('sources');
  await p.locator('.queue-filter [name=kind]').selectOption('INSTITUTION');
  await fill(p,'workId',found.id);
  await by(p,'查找').click();
  await list.getByRole('button').filter({hasText:tag}).first().click();
  assert.equal(await p.locator('[name=alias]').inputValue(),'测试机构原文');
  await fill(p,'q','I1');
  await by(p,'查询匹配候选').click();
  await p.locator('.queue-detail .queue-rows button').filter({hasText:'I1'}).first().click();
  const candidate=p.locator('.queue-detail .queue-detail');
  await fill(candidate,'reason',reason);
  await fill(candidate,'evidenceUrl',proof);
  const review=await submit(candidate,'创建复核','/admin/matches');
  await candidate.getByText('查看复核队列').click();
  await page.locator('.admin-panel[data-page=matches]').waitFor();
  await list.getByRole('button').filter({hasText:tag}).first().click();
  await reject(screen,'/matches/'+review.id);
  await screen.getByText('复核已保存。').waitFor();
  console.log('PASS institution matching, nested results and review');

  p=await route('institutions');
  const state=p.locator('.queue-filter [name=state]');
  await fill(p,'q','示例大学');
  await state.selectOption('disabled');
  await by(p,'查找').click();
  await p.locator('.queue-empty').waitFor();
  await by(p,'重置').click();
  await list.locator('button').first().waitFor();
  assert.equal(await state.inputValue(),'all');
  await state.selectOption('active');
  await by(p,'查找').click();
  await list.getByRole('button').filter({hasText:'示例大学'}).first().click();
  await by(p,'查看历史').click();
  await p.getByText('查看完整记录',{exact:true}).last().waitFor();
  await page.goBack();
  await p.locator('.queue-filter').waitFor();
  assert.equal(await state.inputValue(),'active');
  await page.goForward();
  await by(p,'返回结果列表').click();
  await p.locator('.queue-filter').waitFor();
  console.log('PASS institution states, reset, history and browser navigation');

  p=await route('institution-new');
  await fill(p,'id',tag);
  await fill(p,'name','示例机构 '+tag);
  await fill(p,'country','中国');
  await fill(p,'website','https://'+tag+'.example.org/');
  await fill(p,'evidenceUrl',proof);
  await fill(p,'reason',reason);
  await p.locator('[name=confirmed]').check();
  await submit(p,'登记机构','/institution-register');
  await p.locator('[data-receipt]').filter({hasText:tag}).waitFor();
  await p.getByText('返回机构目录').click();
  p=page.locator('.admin-panel[data-page=institutions]');
  await fill(p,'q',tag);
  await by(p,'查找').click();
  await list.getByRole('button').filter({hasText:tag}).click();
  const edit=p.locator('form').filter({has:by(page,'保存机构资料')});
  await fill(edit,'englishName','Test institute');
  await fill(edit,'reason',reason);
  await fill(edit,'evidenceUrl',proof);
  await edit.locator('[name=confirmed]').check();
  await submit(edit,'保存机构资料','/edit');
  await p.getByText('机构资料已保存。').waitFor();
  await by(p,'返回结果列表').click();
  await list.getByRole('button').filter({hasText:tag}).click();
  assert.equal(await p.locator('[name=englishName]').inputValue(),'Test institute');
  const pause=p.locator('form').filter({has:by(page,'停用机构')});
  await fill(pause,'reason',reason);await fill(pause,'evidenceUrl',proof);
  await pause.locator('[name=confirmed]').check();
  await submit(pause,'停用机构','/state');
  await p.getByText('机构状态已更新。').waitFor();
  console.log('PASS register, edit and disable a test institution');

  p=await route('institution-merge');
  await p.locator('summary').first().click();
  const finder=screen.locator('.record-finder');
  await fill(finder,'q','示例大学');
  await by(finder,'查找').click();
  await by(finder,'选为待合并项').first().click();
  await by(finder,'选为保留项').nth(1).click();
  await by(p,'读取双方与影响范围').click();
  await p.locator('.record-comparison').waitFor();
  await fill(p,'source','I2');
  assert.equal(await by(p,'提交归并').count(),0);
  console.log('PASS pick IDs and invalidate an outdated merge preview');

  p=await route('fields');
  await p.locator('summary').first().click();
  await fill(finder,'q','S1');await by(finder,'查找').click();
  await by(finder,'选择学者').first().click();
  await by(p,'读取学者的登记领域').click();
  await fill(p,'fields','软件工程');
  await fill(p,'sourceName','测试来源');await fill(p,'sourceUrl',proof);await fill(p,'reason',reason);
  await submit(p,'发布研究领域','/fields');
  await p.getByText('研究领域已发布。').waitFor();
  p=await route('taxonomy');
  await by(p,'读取领域分类树').click();
  const nodes=p.locator('.taxonomy-row');
  await by(p,'添加节点').waitFor();
  const count=await nodes.count();
  await by(p,'添加节点').click();
  assert.equal(await nodes.count(),count+1);
  await by(nodes.last(),'移除此节点').click();
  assert.equal(await nodes.count(),count);
  await by(p,'添加节点').click();
  await fill(nodes.last(),'name','试验领域'+tag);
  await fill(p,'sourceName','测试名录');
  await fill(p,'sourceUrl',proof);
  await fill(p,'reason',reason);
  await p.locator('[name=confirmed]').check();
  await submit(p,'发布分类树','/fields/tree');
  await p.getByText(/分类树已发布/).waitFor();
  console.log('PASS scholar lookup and field publishing, taxonomy editing');

  p=await route('works');
  await by(p,'下一页').click();
  await p.getByText(/^第 2 \//).waitFor();
  await by(p,'刷新列表').click();
  await p.locator('[aria-busy]').waitFor({state:'hidden'});
  await p.getByText(/^第 2 \//).waitFor();
  await by(p,'上一页').click();
  await p.getByText(/^第 1 \//).waitFor();
  await fill(p,'q',found.id);
  await by(p,'查找').click();
  await by(p,found.title).click();
  await by(p,'修订与人工锁定').click();
  await by(p,'收起题录编辑').click();
  assert.equal(await by(p,'查看公开修订历史').count(),0);
  await by(p,'返回结果列表').click();
  await p.locator('.queue-filter').waitFor();
  assert.equal(await p.locator('[name=q]').inputValue(),found.id);
  p=await route('changes');
  await p.locator('summary').first().click();
  await fill(finder,'q',tag);await by(finder,'查找').click();
  await by(finder,'选择成果').first().click();
  await by(p,'读取规范题录').click();
  await by(p,'查看公开修订历史').click();
  const lock=p.locator('form').filter({has:by(page,'人工锁定')});
  await fill(lock,'reason',reason);
  await submit(lock,'人工锁定','/lock');
  await by(p,'解除人工锁定').waitFor();
  await fill(p,'title','新题名 '+tag);
  await fill(p,'evidenceUrl',proof);
  await fill(p,'evidence',reason);
  await submit(p,'立即发布题录修订','/revision');
  await p.locator('h3').filter({hasText:'新题名 '+tag}).waitFor();
  await p.locator('[name=id]').fill('not-the-same-id');
  assert.equal(await by(p,'立即发布题录修订').count(),0);
  console.log('PASS paging, refresh, lock and publish changes and stale ID prevention');
  for(const slug of ['audit','imports','statistics','alerts','authorization']){
    p=await route(slug);
    await by(p,'刷新列表').first().click();
    await p.locator('.queue-rows, .queue-empty').first().waitFor();
    if(await list.locator('button').count()){
      await list.locator('button').first().click();
      await p.locator('.queue-detail .migration-facts, .queue-detail details, .queue-detail a').first().waitFor();
      await by(p,'返回结果列表').click();
      await p.locator('.queue-rows').first().waitFor();
    }
  }
  p=await route('quality');
  await p.getByText('查看待裁决冲突').click();
  const conflictPage=page.locator('.admin-panel[data-page=conflicts]');
  await conflictPage.locator('.queue-empty,.queue-rows').first().waitFor();
  assert.equal(await conflictPage.locator('[name=openOnly]').inputValue(),'true');
  p=await route('retention');
  await p.locator('.migration-facts').waitFor();
  assert.equal(await by(p,'回收过期索引').count(),0);
  console.log('PASS audit, imports, tasks, authorizations, quality and retention');

  // Exercise both removal scopes on freshly approved demo claims.
  const owner=await api('auth/login',{username:'researcher',password:'DemoPass2026!'});
  const approve=async(kind,targetId,contributionRole)=>{
    const draft=await api('claims',{kind,targetId,contributionRole,evidence:reason},owner.token);
    const path='claims/'+draft.id+'/actions';
    const submitted=await api(path,{version:draft.version,action:'SUBMIT',reason},owner.token);
    const taken=await api(path,{version:submitted.version,action:'TAKE',reason});
    const approved=await api(path,{version:taken.version,action:'APPROVE',reason});
    assert.equal(approved.state,'APPROVED');
  };
  await approve('PORTAL','S1','');
  await approve('OUTCOME',found.id,'AUTHOR');
  p=await route('authorization');
  const binding=p.locator('[name=binding]');
  const ownerRow=list.getByRole('button').filter({hasText:owner.user.displayName});
  const authPath='admin/authorizations/'+owner.user.id;
  for(const scope of ['outcome','portal']){
    await ownerRow.click();
    const choose=async kind=>binding.selectOption(await binding.locator('[value^="'+kind+':"]').first().getAttribute('value'));
    const confirm=p.locator('[name=confirmed]');
    if(scope==='outcome'){
      await choose('portal');
      await confirm.check();
    }
    await choose(scope);
    assert.equal(await confirm.isChecked(),false);
    await fill(p,'reason',reason);
    await fill(p,'evidenceUrl',proof);
    await confirm.check();
    await submit(p,'撤销授权',authPath);
    await p.getByText('授权已更新。').waitFor();
    const details=await api(authPath);
    assert.equal(details.outcomes.length,0);
    assert.equal(details.portal.length,scope==='outcome'?1:0);
    await by(p,'返回结果列表').click();
    await p.locator('.queue-filter').waitFor();
  }
  assert.equal(await ownerRow.count(),0);
  console.log('PASS remove one work without unbinding the portal, then revoke portal access');

  p=await route('works');
  await fill(p,'q',found.id);
  await by(p,'查找').click();
  const detail=p.locator('.queue-detail');
  for(const [action,next] of [['RETRACT','RETRACTED'],['DELETE','DELETED'],['RESTORE','RETRACTED'],['REINSTATE','ACTIVE']]){
    await by(list,'新题名 '+tag).click();
    const confirm=detail.locator('[name=confirmed]');
    await confirm.check();
    await detail.locator('[name=action]').selectOption(action);
    assert.equal(await confirm.isChecked(),false);
    await fill(detail,'reason',reason);
    await fill(detail,'evidenceUrl',proof);
    await confirm.check();
    const update=await submit(detail,'发布状态变更','/works/'+found.id+'/lifecycle');
    assert.equal(update.afterState,next);
    await detail.getByText('成果状态已发布。').waitFor();
    await by(p,'返回结果列表').click();
    await p.locator('.queue-filter').waitFor();
  }
  console.log('PASS retract, delete, restore previous status, then reinstate');

  const merge=async (slug,left,right,endpoint)=>{
    const mergePage=await route(slug);
    await fill(mergePage,'source',left);
    await fill(mergePage,'target',right);
    await by(mergePage,'读取双方与影响范围').click();
    await mergePage.locator('.record-comparison').waitFor();
    await fill(mergePage,'reason',reason);
    await fill(mergePage,'evidenceUrl',proof);
    await mergePage.locator('[name=confirmed]').check();
    await submit(mergePage,'提交归并',endpoint);
    await mergePage.getByText('归并已发布。').waitFor();
  };
  const duplicate={...sample,title:'重复的隔离样本 '+tag,sourceKey:tag+'d',doi:sample.doi+'d'};
  await api('admin/imports',{requestKey:tag+'d',sourceName:'Test duplicate '+tag,works:[duplicate]});
  const dup=(await api('admin/lifecycle?q='+tag)).items.find(item=>item.title===duplicate.title);
  await merge('merge',dup.id,found.id,'/work-merges');
  await api('admin/institution-register',{requestKey:tag+'-institution',id:tag+'i',details:{
    name:'示例机构 '+tag,englishName:'Test institute',country:'中国',website:'https://'+tag+'.example.org/',
    emailDomain:'',rorId:'',reason},reason,evidenceUrl:proof,duplicatesReviewed:true});
  await merge('institution-merge',tag,tag+'i','/institution-merges');
  console.log('PASS work and institution merges on disposable records');

  const manyPeople={...sample,title:'多署名分页 '+tag,sourceKey:tag+'pages',doi:sample.doi+'pages',
    contributors:Array.from({length:21},(_,index)=>({name:'分页作者'+index,role:'AUTHOR',rawAffiliations:[]}))};
  await api('admin/imports',{requestKey:tag+'pages',sourceName:'Page test '+tag,works:[manyPeople]});
  const manyId=(await api('admin/lifecycle?q='+encodeURIComponent(manyPeople.title))).items[0].id;
  p=await route('sources');
  await fill(p,'workId',manyId);
  await by(p,'查找').click();
  const sourcePage=async (pageNo,count)=>{
    await p.getByText('第 '+pageNo+' 页',{exact:true}).waitFor();
    await p.locator('[aria-busy]').waitFor({state:'hidden'});
    assert.equal(await list.getByRole('button').count(),count);
    await p.getByText('本页记录',{exact:true}).waitFor();
  };
  await sourcePage(1,20);
  await by(p,'下一页').click();
  await sourcePage(2,1);
  assert.equal(await by(p,'下一页').isDisabled(),true);
  await by(p,'刷新列表').click();
  await sourcePage(2,1);
  await by(p,'上一页').click();
  await sourcePage(1,20);
  assert.equal(await p.locator('[name=workId]').inputValue(),manyId);
  console.log('PASS paging signatures without an exact total');
  assert.deepEqual(errors,[]);
}

(async()=>{
  const base=new URL(process.argv[2]);
  assert.ok(base.protocol==='http:'&&['127.0.0.1','localhost'].includes(base.hostname)&&process.argv.includes('--confirm-local-demo'));
  const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH||undefined});
  const page=await browser.newPage({viewport:{width:1368,height:700}});
  try{await exercise(page,base);}
  catch(error){
    console.error('Page',new URL(page.url()).hash,await page.locator('.notice:visible,.admin-error:visible').allTextContents());
    throw error;
  } finally{await browser.close();}
})().catch(error=>{console.error(error);process.exitCode=1;});
