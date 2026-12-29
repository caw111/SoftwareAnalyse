// Run with Playwright installed. Every request is served from the working tree or a local fixture.
const assert = require('node:assert/strict');
const path = require('node:path');
const {chromium} = require('playwright');

async function run() {
  const browser = await chromium.launch({executablePath:process.env.CHROMIUM_PATH || undefined});
  try {
    const page = await browser.newPage();
    page.setDefaultTimeout(5000);
    const errors = [], searches = [], editions = [], topicQueries = [];
    let failNetwork = false, failSummary=false, failStats=true;
    page.on('pageerror', error => errors.push(error.message));
    const root = path.join(__dirname,'../frontend/web');
    const home = 'http://127.0.0.1/api/web/';
    const paper = {id:'p1',type:'PAPER',title:'Query optimization',year:2025,simulated:false};
    let waiting = true, external = 0, saved = false, warming = false;
    const statsRequests = [];
    await page.addInitScript(() => {
      document.addEventListener('academic:catalog', event => {
        const {state,results} = event.detail;
        window.rendered = [state.get('revision'),results.querySelector('article')?.dataset.workId];
      });
      document.addEventListener('academic:detail', event => {
        window.renderedDetail = event.detail.detail.querySelector('h1').textContent;
      });
      Object.defineProperty(navigator,'clipboard',{value:{writeText:async text => window.snapshot=text}});
    });
    await page.route('**/*', async route => {
      const {pathname,searchParams:p} = new URL(route.request().url());
      if (pathname.startsWith('/api/web/')) {
        const file = pathname.slice('/api/web/'.length) || 'index.html';
        if (/^(?:assets\/)?[\w.-]+$/.test(file)) return route.fulfill({path:path.join(root,file)});
        return route.abort();
      }
      const revision = Number(p.get('revision') || 2873);
      if (pathname === '/api/topic-network') {
        if (failNetwork) return route.fulfill({status:503,json:{}});
        return route.fulfill({json:{revision,dataset:p.get('dataset'),
          nodes:[{topic:'artificial-intelligence',papers:42},{topic:'data-mining',papers:23}],
          edges:[{topic:'artificial-intelligence',related:'data-mining',papers:9}]}});
      }
      if (pathname === '/api/topic-network/papers') {
        topicQueries.push(p);
        const more=!p.get('after');
        return route.fulfill({json:{revision,dataset:p.get('dataset'),hasMore:more,
          items:[more?paper:{...paper,id:'p2',title:'Page two'}]}});
      }
      if (pathname === '/api/works') {
        searches.push(p);
        const at = Number(p.get('page') || 0);
        if (at > 1000) return route.fulfill({status:400,json:{message:'请缩小检索范围'}});
        return route.fulfill({json:{revision,page:at,size:10,maxPage:1000,total:213778,items:[paper],dataset:p.get('dataset')||'real'}});
      }
      if (pathname === '/api/works/p1') return route.fulfill({json:{...paper,revision}});
      if (pathname === '/api/reference') {
        if (revision === 2872) return route.fulfill({json:{institutions:[],fields:[],sourceInstitutions:[]}});
        return route.fulfill({json:{institutions:[{id:'I1',name:'甲大学'}],fields:[{name:'Computer Science'}],
          journalRankings:[{scheme:'JCR',tier:'Q2',editionYear:2025}],
          sourceInstitutions:[{name:'Fixture University'}]}});
      }
      if (pathname === '/api/statistics' && saved) {
        statsRequests.push(p);
        if (warming) {
          warming = false;
          return route.fulfill({status:202,json:{statisticsStatus:'PROCESSING',awaitingSnapshot:true}});
        }
        return route.fulfill({json:{revision:2872,currentRevision:2873,snapshotAt:1700000000000,
          metrics:{total:1,papers:1,citationKnown:0,openPapers:0}}});
      }
      if (pathname === '/api/statistics') return route.fulfill({json:waiting ? {revision,statisticsStatus:'PROCESSING'} :
        {revision,metrics:{total:1,papers:1,citationKnown:0,openPapers:0}}});
      if (pathname === '/api/papers/search-expansions') return route.fulfill({json:['query optimization']});
      if (pathname === '/api/papers/external-search') external++;
      if (pathname === '/api/trends') return route.fulfill({json:{downloads:[],keywords:[],vocabulary:[],minSearchClients:3}});
      if (pathname === '/api/auth/me') return route.fulfill({json:{id:'admin-fixture',username:'fixture',role:'ADMIN'}});
      if (pathname === '/api/admin/dashboard') return route.fulfill(failSummary?
        {status:503,json:{code:'BUSY'}}:{json:{claims:[],feedbackPending:2,openConflicts:1,matchOpen:4,generatedAt:Date.now()}});
      if (pathname === '/api/admin/statistics') return route.fulfill(failStats?
        {status:503,json:{code:'BUSY'}}:{json:{catalogRevision:2873,users:19,researchers:3,realCatalogTotal:38,demoCatalogTotal:0}});
      if (pathname === '/api/admin/imports') return route.fulfill({json:{items:[],total:0,page:0,size:20}});
      if (pathname === '/api/admin/catalog-retention') return route.fulfill({json:{currentRevision:2873}});
      if (pathname === '/api/admin/journal-rankings/JCR') {
        editions.push(route.request().postDataJSON());
        return route.fulfill({json:{revision:2874,entries:1}});
      }
      return route.fulfill({json:{items:[],total:0}});
    });
    await page.goto(home+'?q=ai&revision=2872&page=1000');
    const link = name => page.getByRole('link',{name,exact:true});
    const button = name => page.getByRole('button',{name,exact:true});
    await page.locator('article[data-work-id="p1"]').waitFor();
    assert.deepEqual(await page.evaluate(() => window.rendered),['2872','p1']);
    assert.equal(await page.locator('.query-subject').innerText(),'ai');
    assert.match(await page.title(),/^ai · 检索结果/);
    assert.match(await page.locator('#result-summary').innerText(),/213,778/);
    assert.match(await page.locator('#pagination').innerText(),/最多可浏览 1,001 页/);
    assert.equal(await link('下一页').count(),0);
    await button('复制本页链接').click();
    assert.equal(await page.evaluate(() => window.snapshot),home+'?q=ai&revision=2872&page=1000');
    await page.locator('#advanced-search > summary').click();
    await page.locator('#reference-status').filter({hasText:'暂无可用领域'}).waitFor();
    assert.equal(await page.locator('select[name=institution]').isDisabled(),true);
    assert.equal(await page.locator('select[name=jcr]').isVisible(),false);
    await link('用最新数据重查').click();
    await page.locator('#reference-status').filter({hasText:'来源机构按整篇论文匹配'}).waitFor();
    assert.equal(new URL(page.url()).searchParams.get('revision'),'2873');
    assert.equal(new URL(page.url()).searchParams.get('page'),null);
    assert.equal(await page.locator('select[name=institution]').isEnabled(),true);
    assert.equal(await page.locator('#source-institutions option').count(),1);
    assert.equal(await page.locator('select[name=cas]').isVisible(),false);
    await page.locator('select[name=jcr]').selectOption('Q2');
    await page.locator('input[name=sourceInstitution]').fill('Fixture');
    await page.locator('input[name=author]').fill('Alice');
    await page.locator('select[name=type]').selectOption('PATENT');
    assert.equal(await page.locator('input[name=author]').isDisabled(),true);
    await page.locator('select[name=type]').selectOption('PAPER');
    assert.equal(await page.locator('input[name=author]').inputValue(),'Alice');
    await button('检索').click();
    await link('下一页').click();
    await link('上一页').waitFor();
    const query = searches.at(-1);
    assert.equal(query.get('author'),'Alice');
    assert.equal(query.get('sourceInstitution'),'Fixture');
    assert.equal(query.get('jcr'),'Q2');
    assert.equal(query.get('page'),'1');
    assert.equal(query.get('revision'),'2873');
    await button('用相同问题查外部论文').click();
    assert.equal(await page.locator('input[name=problem]').inputValue(),'ai');
    assert.equal(external,0);
    await page.locator('.result-link').first().click();
    await page.locator('#detail h1').waitFor();
    assert.equal(await page.evaluate(() => window.renderedDetail),paper.title);
    assert.equal(await page.title(),paper.title + ' · 论文详情 · 学术成果平台');
    await page.goto(home);
    const by = page.locator('#search-by');
    const primary = page.locator('.query-label input');
    await primary.fill('Alice');
    await by.selectOption('author');
    assert.equal(await primary.getAttribute('name'),'author');
    assert.equal(await primary.inputValue(),'Alice');
    await primary.press('Enter');
    await page.locator('.search-intro h1').filter({hasText:'按作者检索论文'}).waitFor();
    await page.locator('article[data-work-id="p1"]').waitFor();
    assert.equal(searches.at(-1).get('author'),'Alice');
    assert.equal(searches.at(-1).has('q'),false);
    await page.reload();
    assert.equal(await by.inputValue(),'author');
    await page.locator('#advanced-search > summary').click();
    await page.locator('input[name=sourceInstitution]').fill('University');
    await page.locator('input[name=q]').fill('Testing');
    await button('应用筛选').click();
    await page.locator('.query-subject').filter({hasText:'Testing'}).waitFor();
    for (const [field,value] of Object.entries({author:'Alice',sourceInstitution:'University',q:'Testing'})) {
      assert.equal(new URL(page.url()).searchParams.get(field),value);
      assert.equal(await page.locator('input[name='+field+']').count(),1);
    }
    await page.goBack();
    await page.locator('.query-label input[name=author]').waitFor();
    await page.locator('select[name=type]').selectOption('PATENT');
    assert.equal(await by.inputValue(),'q');
    assert.equal(await by.locator('option[value=author]:disabled').count(),1);
    assert.equal(await page.locator('input[name=author]').isDisabled(),true);
    await button('检索').click();
    await page.locator('.search-intro h1').filter({hasText:'授权专利检索结果'}).waitFor();
    assert.equal(new URL(page.url()).searchParams.has('author'),false);
    await page.goto(home+'?q=ai&page=1001');
    await link('保留条件，返回第一页').click();
    await page.locator('article[data-work-id="p1"]').waitFor();
    assert.equal(searches.at(-1).get('q'),'ai');
    assert.equal(searches.at(-1).get('page'),'0');
    saved = true;
    await page.goto(home);
    assert.equal(await page.locator('#results-heading').innerText(),'全部成果');
    await page.locator('article[data-work-id="p1"]').waitFor();
    await page.locator('[data-view="statistics"]').first().click();
    await page.locator('.snapshot-status').filter({hasText:'R2872 → R2873'}).waitFor();
    assert.equal(statsRequests.length,1);
    assert.equal(statsRequests[0].get('latestSnapshot'),'true');
    assert.ok(!statsRequests[0].has('revision'));
    assert.equal(new URL(page.url()).searchParams.get('revision'),'2872');
    assert.equal(await page.locator('[data-wait]').count(),0);
    await page.goto(home+'?view=statistics&revision=2872');
    await page.locator('.snapshot-status').waitFor();
    assert.equal(statsRequests.at(-1).get('revision'),'2872');
    assert.ok(!statsRequests.at(-1).has('latestSnapshot'));
    warming = true;
    await page.goto(home+'?view=statistics');
    await page.locator('.snapshot-status').waitFor({timeout:9000});
    assert.equal(new URL(page.url()).searchParams.get('revision'),'2872');
    assert.equal(statsRequests.at(-1).get('latestSnapshot'),'true');
    assert.ok(!statsRequests.at(-1).has('revision'));
    saved = false;
    await page.goto(home+'?view=statistics');
    await button('暂停自动更新').click();
    waiting = false;
    await button('继续读取').click();
    await page.locator('.stat-card').filter({hasText:'成果总数'}).waitFor();
    await page.evaluate(() => sessionStorage.setItem('academic-workspace-session','fixture'));
    await page.goto(home+'account.html');
    await page.locator('#queue-heading').waitFor();
    await page.locator('.admin-summary .admin-error').waitFor();
    assert.equal(await page.locator('.quick-grid a').count(),6);
    assert.equal(await page.locator('.task-grid [href="#admin/feedback"] strong').innerText(),'2');
    failStats=false;
    await page.locator('.admin-summary .admin-error button').click();
    await page.locator('.admin-summary').getByText('R2873').waitFor();
    failSummary=true;
    await page.reload();
    await page.locator('.admin-response .admin-error').waitFor();
    assert.equal(await page.locator('.task-grid a').count(),4);
    await page.locator('.admin-summary').getByText('R2873').waitFor();
    await page.setViewportSize({width:360,height:720});
    await button('全部管理功能').click();
    await page.locator('.admin-switch a[href="#admin/imports"]').click();
    await page.locator('.admin-tabs a[href="#admin/rankings"]').click();
    await page.getByText('发布已授权的期刊分区名录',{exact:true}).waitFor();
    assert.equal(await page.locator('.admin-switch [aria-current]').getAttribute('href'),'#admin/imports');
    await page.setViewportSize({width:1280,height:850});
    const file = page.locator('input[name=edition]');
    const confirm = page.locator('input[name=authorized]');
    const upload = entries => file.setInputFiles({name:'fixture.json',mimeType:'application/json',
      buffer:Buffer.from(JSON.stringify({scheme:'JCR',editionYear:2025,sourceName:'合成名录',sourceUrl:'https://example.org/',entries}))});
    await upload([]);
    await confirm.check();
    await button('核对并发布名录').click();
    await page.getByText(/请提供 1 至 50,000 条完整记录/).waitFor();
    assert.equal(editions.length,0);
    await upload([{venue:'Journal',subject:'Test',tier:'Q2'}]);
    assert.equal(await confirm.isChecked(),false);
    await confirm.check();
    await Promise.all([page.waitForEvent('dialog').then(dialog => dialog.dismiss()),button('核对并发布名录').click()]);
    assert.equal(editions.length,0);
    await Promise.all([page.waitForEvent('dialog').then(dialog => dialog.accept()),button('核对并发布名录').click()]);
    await page.getByText(/已发布到 R2874/).waitFor();
    assert.equal(editions.length,1);
    assert.equal(editions[0].baseRevision,2873);
    assert.equal(editions[0].publishAuthorized,true);
    await page.evaluate(() => sessionStorage.removeItem('academic-workspace-session'));
    // Topic navigation is keyboard accessible. It must keep the current dataset.
    failNetwork=true;
    await page.goto(home + '?dataset=demo');
    await button('展开主题图谱').click();
    await page.locator('#topic-dialog').getByText('暂时无法读取主题数据。').waitFor();
    failNetwork=false;
    await page.locator('#topic-dialog').getByRole('button',{name:'重试'}).click();
    const map=page.locator('#topic-dialog');
    await map.locator('.topic-papers a').first().waitFor();
    assert.equal(await map.locator('.topic-chart .topic-node').count(),2);
    const plot=await map.locator('.topic-chart').boundingBox();
    await page.mouse.click(plot.x+plot.width*.5,plot.y+plot.height*.30);
    await map.getByRole('button',{name:'设为中心主题'}).waitFor();
    assert.equal(await map.locator('.topic-evidence-head b').innerText(),'9');
    await map.locator('.topic-papers a').first().waitFor();
    assert.equal(topicQueries.at(-1).get('related'),'data-mining');
    assert.equal(topicQueries.at(-1).get('dataset'),'demo');
    assert.equal(topicQueries.at(-1).get('revision'),'2873');
    await map.getByRole('button',{name:'下一页'}).click();
    await map.getByText('Page two').waitFor();
    assert.equal(topicQueries.at(-1).get('after'),'p1');
    await map.getByRole('button',{name:'上一页'}).click();
    const evidence=map.locator('.topic-papers a').first();
    assert.equal(await evidence.getAttribute('href'),'?dataset=demo&revision=2873&work=p1');
    await page.keyboard.press('Escape');
    assert.equal(await button('展开主题图谱').getAttribute('aria-expanded'),'false');
    assert.ok(await page.locator('#open-topics').evaluate(el=>el===document.activeElement));
    await page.setViewportSize({width:320,height:740});
    await button('展开主题图谱').click();
    await map.locator('[data-map-topic="data-mining"]').click();
    await button('设为中心主题').click();
    assert.equal(await map.locator('select').inputValue(),'data-mining');
    assert.ok(await map.evaluate(el=>el.scrollWidth<=el.clientWidth+1));
    await map.getByRole('link',{name:'按此主题检索题名'}).click();
    await page.waitForURL(/topic=data-mining/);
    assert.equal(await button('展开主题图谱').getAttribute('aria-expanded'),'false');
    await page.locator('.preview-open').first().click();
    await page.locator('.quick-reader .preview-abstract').waitFor();
    assert.equal(await page.locator('.quick-reader h3').textContent(),paper.title);
    assert.equal(searches.at(-1).get('dataset'),'demo');
    await page.keyboard.press('Escape');
    await page.locator('dialog.quick-reader').waitFor({state:'detached'});
    assert.equal(await page.locator('.batch-tools select').isVisible(),false);
    await page.setViewportSize({width:1280,height:800});
    // Keyboard search, accessible match text and an uninterrupted return from a paper.
    await page.goto(home + '?dataset=demo');
    await page.locator('.result-link').first().waitFor();
    await page.keyboard.press('/');
    assert.equal(await page.evaluate(() => document.activeElement.name),'q');
    await page.keyboard.type('Query');
    await page.keyboard.press('Enter');
    await page.locator('.result-link mark').waitFor();
    await link(paper.title).waitFor();
    await button('紧凑列表').click();
    await page.locator('.choose-work').first().check();
    await page.locator('.batch-tools select').selectOption('csv');
    await link(paper.title).click();
    await link('返回检索结果').click();
    await page.locator('.choose-work').first().waitFor();
    assert.ok(await page.locator('.choose-work').first().isChecked());
    assert.equal(await page.locator('.batch-tools select').inputValue(),'csv');
    assert.equal(await button('紧凑列表').getAttribute('aria-pressed'),'true');
    await page.getByLabel('跳转页码').fill('3');
    await button('跳转').click();
    await page.locator('.page-count').filter({hasText:'第 3 '}).waitFor();
    assert.equal(searches.at(-1).get('page'),'2');
    await page.getByRole('button',{name:'清空选集'}).click();
    await page.locator('#advanced-search > summary').click();
    await page.locator('input[name=fromYear]').fill('2022');
    await page.locator('select[name=sort]').selectOption('year');
    await page.locator('#applied-filters a').filter({hasText:'2022'}).click();
    await page.locator('.result-link').first().waitFor();
    assert.equal(searches.at(-1).get('q'),'Query');
    assert.equal(searches.at(-1).get('from'),null);
    assert.equal(searches.at(-1).get('sort'),'year');
    assert.equal(searches.at(-1).get('page'),'0');
    await page.locator('#advanced-search > summary').click();
    await page.locator('input[name=author]').waitFor();
    await page.evaluate(() => window.scrollTo(0,0));
    for (const width of [320,390,620,768,841,1024,1100,1280,1366]) {
      await page.setViewportSize({width,height:860});
      const issues = await page.evaluate(() => {
        const problems = [];
        const toolbar = [...document.querySelectorAll('.sort-by select,#advanced-search>summary,#external-search>summary')];
        const [sort,advanced,external] = toolbar.map(control => control.getBoundingClientRect());
        for (const box of [advanced,external]) {
          if (Math.abs(box.top-sort.top) > 0.5 || Math.abs(box.bottom-sort.bottom) > 0.5) problems.push('toolbar alignment');
        }
        const gap = advanced.left-sort.right;
        if (gap <= 0 || Math.abs(external.left-advanced.right-gap) > 0.5) problems.push('toolbar spacing');
        const controls = [...toolbar,...document.querySelectorAll('.primary-filters input,.primary-filters select,.reset-button')];
        for (const control of controls) {
          const rect = control.getBoundingClientRect();
          const hit = document.elementFromPoint(rect.left + rect.width/2,rect.top + rect.height/2);
          if (!control.contains(hit)) problems.push(control.name || control.textContent);
        }
        if (document.documentElement.scrollWidth > innerWidth) problems.push('overflow');
        return problems;
      });
      assert.deepEqual(issues,[], 'Filter controls at ' + width + 'px: ' + issues.join(', '));
    }
    // Simulate the provider locally. A saved query, history navigation and clearing variants never spend quota.
    const translations = [];
    const languages = require('node:fs').readFileSync(path.join(__dirname,'../backend/src/main/resources/baidu-languages.tsv'),'utf8')
      .trim().split(/\r?\n/).map(line=>{const [code,zh,en]=line.split('\t');return {code,zh,en};});
    await page.route('**/api/works/expansions',async route=>{
      if (route.request().method()==='GET') return route.fulfill({json:languages});
      const body = route.request().postDataJSON();
      translations.push(body);
      if (body.q==='失败') return route.fulfill({status:429,json:{message:'翻译繁忙'}});
      if (body.q==='旧请求') await new Promise(resolve=>setTimeout(resolve,300));
      return route.fulfill({json:{queries:body.languages.includes('jp')?['全固体電池']:['solid-state battery','твердотельный аккумулятор']}});
    });
    await page.route(url=>url.pathname==='/api/works',route=>{
      const p = new URL(route.request().url()).searchParams;
      searches.push(p);
      const variants = p.getAll('variant');
      const items = p.get('q')==='有结果' || variants.length && p.get('q')!=='仍为空' ? [paper] : [];
      return route.fulfill({json:{revision:2873,page:Number(p.get('page')||0),size:10,total:items.length,items,
        effectiveFilters:{variants},dataset:'real',searchAgentEnabled:true,
        baiduTranslation:{defaultLanguages:['en','zh','ru'],localTerms:p.get('q')==='模型路由'?['model routing']:[],canTranslate:p.get('q')!=='10.1234/demo'}}});
    });
    const submit = async q=>{
      await page.locator('input[name=q]').fill(q);
      await button('检索').click();
    };
    await page.goto(home+'?q=有结果&type=PAPER');
    const translate = button('百度翻译扩展检索');
    await translate.waitFor();
    await submit('有结果');
    await page.locator('.result-card').first().waitFor();
    assert.equal(translations.length,0);
    await submit('模型路由');
    await page.locator('.variant-chip').filter({hasText:'model routing'}).waitFor();
    assert.equal(translations.length,0);
    assert.equal(searches.at(-1).get('type'),'PAPER');
    assert.equal(searches.at(-1).get('revision'),'2873');
    await submit('固态电池');
    await link('清除扩展').waitFor();
    assert.deepEqual(translations,[{q:'固态电池',languages:['en','zh','ru']}]);
    assert.equal(searches.at(-1).get('type'),'PAPER');
    assert.equal(searches.at(-1).get('revision'),'2873');
    assert.equal(searches.at(-1).getAll('variant').length,2);
    await link('清除扩展').click();
    await page.locator('#results .empty-state').waitFor();
    await translate.click({button:'right'});
    const picker = page.locator('.translation-picker');
    await picker.locator('input[value=jp]').waitFor();
    assert.equal(await picker.locator('input[type=checkbox]').count(),201);
    await picker.locator('input[value=jp]').check();
    assert.ok(await picker.locator('input[value=fra]').isDisabled());
    for (const code of ['en','ru','zh']) await picker.locator('input[value='+code+']').uncheck();
    await picker.locator('input[type=search]').fill('French');
    await picker.locator('input[value=fra]').check();
    await button('保存并检索').click();
    await page.locator('.variant-chip').filter({hasText:'全固体電池'}).waitFor();
    assert.deepEqual(translations[1],{q:'固态电池',languages:['jp','fra']});
    await page.reload();
    await page.setViewportSize({width:360,height:740});
    await button('设置翻译语种').click();
    await picker.locator('input[value=jp]').waitFor();
    assert.ok(await picker.locator('input[value=jp]').isChecked());
    assert.equal(await picker.evaluate(p=>p.scrollWidth>p.clientWidth),false);
    await page.keyboard.press('Escape');
    await picker.waitFor({state:'detached'});
    await submit('仍为空');
    await link('清除扩展').waitFor();
    assert.equal(translations.length,3);
    await page.locator('#auto-translation').uncheck();
    await submit('关闭自动');
    await page.locator('#results .empty-state').waitFor();
    await page.reload();
    await page.locator('#results .empty-state').waitFor();
    const auto=page.locator('#auto-translation');
    assert.equal(await auto.isChecked(),false);
    for(const theme of ['dark','light']){
      await page.locator('button[data-theme='+theme+']').evaluate(button=>button.click());
      const off=await auto.evaluate(input=>{
        const track=getComputedStyle(input),knob=getComputedStyle(input,'::before');
        return {track:track.backgroundColor,border:track.borderColor,width:parseFloat(track.borderWidth),
          thumb:knob.backgroundColor,left:parseFloat(knob.left)};
      });
      assert.ok(off.width>=1 && off.border!==off.track && off.thumb!==off.track,theme+' switch must remain visible without focus');
      await auto.focus();
      await page.keyboard.press('Space');
      assert.ok(await auto.isChecked());
      assert.ok(await auto.evaluate((input,left)=>parseFloat(getComputedStyle(input,'::before').left)>left,off.left));
      await page.keyboard.press('Space');
      assert.equal(await auto.isChecked(),false);
    }
    assert.equal(translations.length,3);
    await translate.click();
    await link('清除扩展').waitFor();
    assert.equal(translations.length,4);
    await page.locator('#auto-translation').check();
    await submit('10.1234/demo');
    await page.locator('#results .empty-state').waitFor();
    assert.equal(await translate.count(),0);
    await submit('失败');
    await page.getByText('翻译繁忙',{exact:true}).waitFor();
    assert.equal(translations.length,5);
    assert.ok(await translate.isEnabled());
    const pending = page.waitForRequest(r=>r.url().endsWith('/works/expansions'));
    await submit('旧请求');
    await pending;
    await submit('有结果');
    await page.locator('.result-card').first().waitFor();
    await page.waitForTimeout(400);
    assert.equal(new URL(page.url()).searchParams.has('variant'),false);
    assert.equal(translations.length,6);
    await page.route('**/api/works/project1*', route=>route.fulfill({json:{
      id:'project1',type:'PROJECT',title:'项目详情',revision:2873,abstractText:'研究说明',
      details:{currentOutcomes:'初期成果',startDate:'2025-07-01',projectCategory:'重点项目'}
    }}));
    await page.goto(home+'?work=project1');
    await page.locator('.project-outcomes').waitFor();
    assert.equal(await page.locator('.detail-summary .detail-abstract').innerText(),'研究说明');
    assert.equal(await page.locator('.project-outcomes p').innerText(),'初期成果');
    assert.match(await page.locator('.project-outcomes a').getAttribute('href'),/project=project1/);
    assert.match(await page.locator('.project-plan').innerText(),/2025-07-01/);
    assert.match(await page.locator('.project-plan').innerText(),/未提供/);
    assert.equal(await page.locator('.detail-side dd').first().evaluate(node=>getComputedStyle(node).color),
      await page.locator('body').evaluate(node=>getComputedStyle(node).color));
    assert.deepEqual(errors,[]);
    console.log('Catalog browser fixtures passed.');
  } finally {
    await browser.close();
  }
}
run().catch(error => {console.error(error);process.exitCode=1;});
