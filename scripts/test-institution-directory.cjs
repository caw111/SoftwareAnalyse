// Offline browser regression for an empty registry, real affiliations and the two registration routes.
const assert = require('node:assert/strict');
const path = require('node:path');
const {chromium} = require('playwright');
const root = path.resolve(__dirname,'../frontend/web');
const home = 'http://127.0.0.1/api/web/';
const catalog = home + 'directory.html?view=institutions';

async function run() {
  const browser = await chromium.launch({executablePath:process.env.CHROMIUM_PATH || undefined});
  try {
    const page = await browser.newPage({viewport:{width:390,height:844}});
    page.setDefaultTimeout(7000);
    const errors = [], references = [];
    const sources = Array.from({length:21},(_,i)=>({name:'A & B Institute '+i,count:100-i}));
    let items = [], role = 'USER', fail = false;
    page.on('pageerror',e=>errors.push(e.message));
    await page.route('**/*',async route=>{
      const url = new URL(route.request().url());
      if (url.href.startsWith(home)) {
        const name = url.pathname.slice('/api/web/'.length);
        if (/^(?:assets\/)?[\w.-]+$/.test(name)) return route.fulfill({path:path.join(root,name)});
        return route.abort();
      }
      const user = {id:'test',username:'local',role};
      if (url.pathname==='/api/auth/restore') return route.fulfill({json:{token:'fixture',user}});
      if (url.pathname==='/api/auth/me') return route.fulfill({json:user});
      if (url.pathname==='/api/reference') {
        references.push(url.searchParams.toString());
        if (fail) return route.fulfill({status:503,json:{}});
        return route.fulfill({json:{revision:19,sourceInstitutions:sources}});
      }
      if (url.pathname==='/api/institutions') return route.fulfill({json:{revision:19,page:0,size:20,total:items.length,items}});
      return route.fulfill({json:{items:[],total:0}});
    });
    await page.goto(catalog);
    const rows = page.locator('.source-institution');
    await rows.first().waitFor();
    assert.equal(await rows.count(),20);
    assert.equal(await page.locator('body').evaluate(el=>el.scrollWidth<=innerWidth),true);
    assert.deepEqual(references,['dataset=real&revision=19']);
    await page.getByRole('button',{name:'下一页'}).click();
    await rows.getByText('A & B Institute 20',{exact:true}).waitFor();
    assert.equal(await rows.count(),1);
    const papers = new URL(await rows.locator('a').evaluate(a=>a.href));
    assert.equal(papers.searchParams.get('sourceInstitution'),sources[20].name);
    assert.equal(papers.searchParams.get('revision'),'19');
    assert.equal(papers.searchParams.has('institution'),false);
    await page.fill('[name=q]','a & b institute 4');
    await page.press('[name=q]','Enter');
    await rows.getByText('A & B Institute 4',{exact:true}).waitFor();
    assert.equal(await rows.count(),1);
    await page.goto(catalog+'&state=disabled');
    await page.locator('.directory-empty').waitFor();
    assert.equal(await rows.count(),0);
    items=[{name:'清华大学',id:'INST-THU',englishName:'Tsinghua University',state:'ACTIVE'}];
    fail=true;
    await page.goto(catalog);
    await page.getByText('暂时无法读取论文署名机构。').waitFor();
    const record = page.locator('article').filter({hasText:'清华大学'});
    assert.match(await record.getByText('查看机构资料').getAttribute('href'),/id=INST-THU/);
    assert.match(await record.getByText('按署名机构检索论文').getAttribute('href'),/sourceInstitution=Tsinghua\+University/);
    fail=false;
    await page.getByText('重新载入').click();
    await rows.first().waitFor();
    await page.getByText('申请登记机构').click();
    await page.locator('.claim-form input[name=website]').waitFor();
    role='ADMIN';
    await page.goto(catalog);
    await page.getByText('申请登记机构').click();
    await page.locator('[data-page=institution-new] input[name=website]').waitFor();
    assert.deepEqual(errors,[]);
    console.log('PASS institution directory, bylines, pagination, failure recovery and registration');
  } finally { await browser.close(); }
}
run().catch(e=>{console.error(e);process.exitCode=1;});
