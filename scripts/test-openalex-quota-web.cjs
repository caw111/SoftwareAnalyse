// Run with Playwright installed. The loopback server and account data are disposable.
const assert = require('node:assert/strict');
const {createServer} = require('node:http');
const {readFile} = require('node:fs/promises');
const path = require('node:path');
const {chromium} = require('playwright');

async function run() {
  const root = path.join(__dirname,'../frontend/web');
  const server = createServer(async (req,res) => {
    const file = new URL(req.url,'http://localhost').pathname.slice(1);
    if (!/^[\w.-]+$/.test(file)) { res.writeHead(404).end(); return; }
    try {
      const data = await readFile(path.join(root,file));
      const type = {'.js':'application/javascript','.css':'text/css','.html':'text/html'}[path.extname(file)];
      res.writeHead(200,{'Content-Type':type || 'application/octet-stream'}).end(data);
    } catch { res.writeHead(404).end(); }
  });
  await new Promise(resolve => server.listen(0,'127.0.0.1',resolve));
  const browser = await chromium.launch({executablePath:process.env.CHROMIUM_PATH || undefined});
  try {
    const page = await browser.newPage();
    page.setDefaultTimeout(3500);
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    let role = 'USER', member = {bound:false};
    const account = {bound:true, id:'member-1', label:'测试成员', status:'OK', dailyBudgetUsd:1,
      dailyUsedUsd:.125, dailyRemainingUsd:.875, resetsAt:Date.now()+600000, checkedAt:Date.now()};
    const project = {...account,id:'project',label:'项目账户',dailyUsedUsd:1,dailyRemainingUsd:0};
    let refreshed = false, concurrentChecks = 0, maxChecks = 0;
    const checked = [];
    await page.route('**/api/**', async route => {
      const req = route.request(), url = new URL(req.url()).pathname;
      let result;
      if (url === '/api/auth/me') result = {id:'me',username:'me',displayName:'测试成员',role};
      else if (url === '/api/me/openalex-quota') {
        if (req.method() === 'PUT') {
          assert.deepEqual(req.postDataJSON(),{apiKey:'fixture-only',consent:true});
          member = account;
        }
        if (req.method() === 'DELETE') member = {bound:false};
        result = member;
      } else if (url === '/api/admin/crawl/openalex-quotas') result = [account,project];
      else if (url.startsWith('/api/admin/crawl/openalex-quotas/') && url.endsWith('/refresh')) {
        assert.equal(req.method(),'POST');
        maxChecks = Math.max(maxChecks,++concurrentChecks);
        await new Promise(resolve => setTimeout(resolve,25));
        concurrentChecks--;
        checked.push(url.split('/').at(-2));
        refreshed = true;
        result = url.includes('/project/') ? project :
          {...account,status:'UPSTREAM_UNAVAILABLE',dailyBudgetUsd:null,dailyUsedUsd:null,dailyRemainingUsd:null,resetsAt:null};
      } else if (url === '/api/admin/crawl/tasks') {
        const fields = [{scopeKey:'openalex:primary_topic.field.id:17'},
          {openAlexFieldId:17,openAlexPartition:'AI_SOFTWARE'},{openAlexFieldId:17,openAlexPartition:'OTHER_CS'}];
        result = {items:fields.map((field,i) => ({id:'task'+i,sourceId:'openalex',mode:'BACKFILL',state:'SUCCESS',
          ...field,queryText:'',createdAt:Date.now(),maxRecords:100})),total:3};
      } else if (url.endsWith('/sources') || url.endsWith('/paper-documents')) result = [];
      else result = {items:[],total:0};
      await route.fulfill({json:result});
    });
    await page.addInitScript(() => sessionStorage.setItem('academic-workspace-session','fixture-session'));
    const home = 'http://127.0.0.1:'+server.address().port+'/account.html';
    await page.goto(home);
    await page.getByRole('button',{name:'我的 OpenAlex 额度'}).click();
    const input = page.getByLabel('OpenAlex API Key');
    assert.equal(await input.getAttribute('type'),'password');
    await input.fill('fixture-only');
    await page.getByRole('checkbox',{name:/授权/}).check();
    await page.getByRole('button',{name:'绑定并授权'}).click();
    await page.getByText('0.875',{exact:true}).waitFor();
    assert.equal(await page.getByText('fixture-only',{exact:true}).count(),0);
    await page.getByRole('button',{name:'撤销授权'}).click();
    await input.waitFor();
    assert.equal(await input.inputValue(),'');
    role = 'ADMIN';
    await page.reload();
    await page.getByRole('button',{name:'来源采集'}).click();
    await page.locator('[data-tasks]').getByText(/计算机科学 · 上限/).waitFor();
    await page.locator('[data-tasks]').getByText(/计算机科学 · 人工智能与软件/).waitFor();
    await page.locator('[data-tasks]').getByText(/计算机科学 · 其他子领域/).waitFor();
    const panel = page.getByRole('region',{name:'OpenAlex 账户额度'});
    await panel.getByText('0.875',{exact:true}).waitFor();
    const memberRow = panel.getByRole('row').filter({hasText:'测试成员'});
    await memberRow.getByRole('button',{name:'查询额度'}).click();
    await memberRow.getByText('查询服务暂不可用',{exact:true}).waitFor();
    assert.equal(await memberRow.getByText('0',{exact:true}).count(),0);
    assert.equal(await panel.getByRole('row').filter({hasText:'项目账户'}).getByText('0',{exact:true}).count(),1);
    assert.ok(refreshed);
    await panel.getByRole('button',{name:'查询全部额度'}).click();
    await panel.getByText('查询完成，1 个账户已更新，1 个账户未取得额度。').waitFor();
    assert.deepEqual(checked,['member-1','member-1','project']);
    assert.equal(maxChecks,1);
    assert.deepEqual(errors,[]);
    console.log('PASS 绑定、撤销、管理员逐账户查看、零余额与查询失败');
  } finally { await browser.close(); await new Promise(resolve => server.close(resolve)); }
}
run().catch(error => { console.error(error); process.exitCode = 1; });
