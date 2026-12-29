// Exercise localization with an offline catalog, including metadata that looks like UI text.
const assert = require('node:assert/strict');
const {chromium} = require('playwright');
const path = require('node:path');
const root = path.resolve(__dirname, '../frontend/web');
const home = 'http://127.0.0.1/api/web/';
async function audit() {
  const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH || undefined});
  try {
    const page=await browser.newPage({viewport:{width:390,height:844}});
    const errors=[];
    page.on('pageerror', e=>errors.push(e.message));
    page.setDefaultTimeout(12500);
    const paper={id:'p1',title:'论文',type:'PAPER',year:2025,abstractText:'摘要',abstractSnippet:'摘要',contributors:[{name:'Author'}],citationCount:3,simulated:true,revision:7,contentRevision:5};
    const graph={dataset:'demo',revision:7,nodes:[{id:'p',name:'A. Name'},{id:'q',name:'B. Name'}],
      edges:[{source:'p',target:'q',weight:2}],metrics:{nodes:2,edges:1,totalPapers:2,isolatedNodes:0,unidentifiedContributions:0},notes:'Fixture'};
    const longTitle='LLM-Based Test-Driven Interactive Code Generation: User Study and Empirical Evaluation ' + 'x'.repeat(80);
    const fixtures={
      '/api/works':{revision:7,dataset:'demo',page:0,size:10,maxPage:1000,total:22,items:[paper]},
      '/api/works/p1':paper,
      '/api/works/intent':{filters:{q:'query',type:'PAPER',from:2023,to:2025},alternatives:[],warnings:['开源代码暂无可靠筛选依据，已保留全文获取设置。'],mode:'rules'},
      '/api/trends':{downloads:[],keywords:[],vocabulary:[],minSearchClients:3},
      '/api/reference':{institutions:[],sourceInstitutions:[],fields:[]},
      '/api/statistics':{revision:7,metrics:{total:1,papers:1,citationKnown:0,openPapers:0},types:[{type:'PAPER',count:1}],years:[{year:2025,count:1}]},
      '/api/scholars':{revision:7,page:0,size:20,total:2,items:[
        {id:'s1',name:'Alice',bylineInstitutions:['University A','Lab B'],exampleWork:longTitle,exampleWorkYear:2025,exampleWorkId:'p1'},
        {id:'s2',name:'Bob',institutionName:'Institute C',bylineInstitutions:['Old affiliation'],exampleWork:'Unlinked title'}]},
      '/api/scholars/s1/fields':{fields:[]},
      '/api/topic-network':{dataset:'demo',revision:7,nodes:[{topic:'databases',papers:1}],edges:[]},
      '/api/topic-network/papers':{dataset:'demo',revision:7,items:[paper],hasMore:false},
      '/api/graph':graph,
    };
    fixtures['/api/scholars/s1/portal']={
      scholar:fixtures['/api/scholars'].items[0],works:{revision:7,items:[],total:0},candidateTotal:0,
      statistics:{metrics:{total:0}},notes:'Test profile'
    };
    const intentRequests=[];
    await page.route('**/*',async route=>{
      const url=new URL(route.request().url());
      if (url.href.startsWith(home)) {
        const file=url.pathname.slice('/api/web/'.length)||'index.html';
        if (!/^(?:assets\/)?[\w.-]+$/.test(file))return route.abort();
        return route.fulfill({path:path.join(root,file)});
      }
      if(url.pathname==='/api/works/intent'){
        const auth=route.request().headers().authorization;
        if(route.request().method()==='GET'){
          assert.equal(auth,undefined);
          return route.fulfill({json:{modelAvailable:true,modelProvider:'deepseek'}});
        }
        intentRequests.push({body:route.request().postDataJSON(),auth});
        if(auth==='Bearer expired')return route.fulfill({status:401,json:{message:'登录已过期'}});
      }
      return route.fulfill({json:fixtures[url.pathname]||{items:[],total:0}});
    });
    await page.addInitScript(()=>{
      localStorage.setItem('academic-display-v1',JSON.stringify({language:'en'}));
      const draw=CanvasRenderingContext2D.prototype.fillText;
      window.paintLabels=[];
      CanvasRenderingContext2D.prototype.fillText=function(...args){window.paintLabels.push(args[0]);return draw.apply(this,args)};
    });
    async function verify(view) {
      await page.evaluate(()=>new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve))));
      const leftovers=await page.evaluate(()=>{
        const issues=[];
        for(const el of document.querySelectorAll('title,body *')){
          if(el.closest('script,style,noscript,.pref-tools,[translate=no],datalist,textarea'))continue;
          const fields=[...el.childNodes].filter(c=>c.nodeType===3).map(c=>c.data);
          for(const key of ['title','aria-label','placeholder','alt'])fields.push(el.getAttribute(key));
          for(const item of fields)if(item && /[\u3400-\u9fff]/.test(item.replace('Select 论文','')))issues.push([el.tagName,el.className,item.trim()]);
        }
        return [...new Set(issues.map(v=>JSON.stringify(v)))];
      });
      assert.deepEqual(leftovers,[],view+' UI');
      assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),390,view+' should fit a mobile viewport');
    }
    await page.goto(home+'?dataset=demo&q=abc');
    await page.locator('.result-link').first().waitFor();
    await verify('catalog');
    await page.locator('#open-topics').click();
    await page.locator('.topic-papers a').first().waitFor();
    await verify('topic network');
    assert.equal(await page.locator('.topic-papers a').first().innerText(),paper.title);
    await page.keyboard.press('Escape');
    assert.match(await page.locator('.choose-work').getAttribute('aria-label'),/^Select 论文$/);
    assert.equal(await page.locator('.result-link').first().innerText(),paper.title);
    assert.equal(await page.locator('.result-description').first().innerText(),paper.abstractSnippet);
    const prompt=await page.evaluate(()=>window.uiText('切换条件或目录版本会清空已选的 7 条成果。继续切换？'));
    assert.match(prompt,/7 selected records/);
    const csv=await page.evaluate(p=>window.PaperTools.build([p],'csv').text(),paper);
    assert.ok(csv.includes(paper.title));
    assert.doesNotMatch(csv.split('\r\n')[0],/[\u3400-\u9fff]/);
    await page.locator('[data-language="zh-CN"]').evaluate(button=>button.click());
    assert.match(await page.locator('#search-intent').innerText(),/提取检索条件/);
    assert.equal(await page.locator('input[name=q]').inputValue(),'abc');
    await page.locator('[data-language="en"]').evaluate(button=>button.click());
    await page.locator('#search-intent').click();
    await page.locator('[name=intent-type]').waitFor();
    await page.getByText('Re-analyze with DeepSeek',{exact:true}).click();
    assert.match(await page.locator('.lab-model .lab-hint').innerText(),/original question.*DeepSeek.*Charges may apply/);
    const login=page.getByRole('link',{name:'Sign in to use DeepSeek'});
    const agree=page.getByRole('button',{name:'Send question and analyze'});
    assert.equal(await login.getAttribute('href'),'account.html?dataset=demo#login');
    assert.equal(await agree.count(),0);
    await verify('intent');
    for(const session of ['expired','signed-in']){
      await page.keyboard.press('Escape');
      await page.evaluate(value=>sessionStorage.setItem('academic-workspace-session',value),session);
      await page.locator('#search-intent').click();
      await page.getByText('Re-analyze with DeepSeek',{exact:true}).click();
      assert.deepEqual(intentRequests.at(-1),{body:{q:'abc',allowModel:false},auth:undefined});
      await agree.click();
      if(session==='expired')await login.waitFor();
      else await page.locator('[name=intent-type]').waitFor();
      assert.deepEqual(intentRequests.at(-1),{body:{q:'abc',allowModel:true},auth:'Bearer '+session});
    }
    assert.equal(intentRequests.length,5);
    await page.evaluate(()=>sessionStorage.removeItem('academic-workspace-session'));
    assert.equal(await page.locator('.lab-model').count(),0);
    await page.keyboard.press('Escape');
    await page.goto(home+'?dataset=demo&work=p1');
    await page.locator('.detail-title').waitFor();
    await verify('paper');
    const options = page.getByRole('link',{name:'Full-text options'});
    assert.match(await options.getAttribute('href'),/relations\.html\?dataset=demo&revision=7&id=p1#fulltext-access$/);
    assert.equal(await page.locator('.detail-title').innerText(),paper.title);
    assert.equal(await page.locator('.detail-abstract').innerText(),paper.abstractText);
    await page.goto(home+'?dataset=demo&view=statistics');
    await page.locator('#statistics .stat-section').first().waitFor();
    await verify('statistics');
    for (const view of ['scholars','institutions','network','resolve']) {
      await page.goto(home+'directory.html?view='+view+'&dataset=demo');
      if(view==='scholars'){
        const rows=page.locator('.entry-affiliation');
        await rows.first().waitFor();
        assert.match(await rows.first().innerText(),/Affiliation · University A · Lab B/);
        assert.match(await rows.last().innerText(),/Profile institution · Institute C/);
        const title=page.locator('.entry-fields a');
        assert.equal(await title.getAttribute('href'),'./?dataset=demo&revision=7&work=p1');
        assert.equal(await title.innerText(),longTitle);
        assert.equal(await page.locator('.entry-fields bdi').innerText(),'Unlinked title');
        for(const width of [1793,1100,320,390]){
          await page.setViewportSize({width,height:844});
          const tabsFit=await page.locator('#directory-nav a').evaluateAll(tabs=>tabs.every(tab=>tab.scrollWidth<=tab.clientWidth+1));
          assert.ok(tabsFit,'Directory links should not run together at '+width+'px');
          const readable=await title.evaluate(link=>{
            const style=getComputedStyle(link);
            const meta=link.closest('.entry-meta').getBoundingClientRect();
            const label=link.previousElementSibling.getBoundingClientRect();
            const box=link.getBoundingClientRect();
            return !link.translate && style.padding==='0px' && style.borderWidth==='0px' &&
              box.top>=label.bottom && box.bottom<=meta.bottom+1 && box.left>=meta.left-1 && box.right<=meta.right+1 &&
              link.scrollWidth<=link.clientWidth+1 && link.scrollHeight<=link.clientHeight+1;
          });
          assert.ok(readable,'The complete paper title should wrap below its label at '+width+'px');
        }
      }
      if(view==='network'){
        await page.locator('canvas').waitFor();
        await page.getByRole('button',{name:'By distance'}).click();
        await page.waitForFunction(()=>window.paintLabels.includes('1 hop'));
        await page.locator('[data-language="zh-CN"]').evaluate(button=>button.click());
        await page.waitForFunction(()=>window.paintLabels.includes('1 跳'));
        await page.locator('[data-language="en"]').evaluate(button=>button.click());
      }
      await verify(view);
      if(view==='scholars'){
        await page.locator('.directory-entry .dir-text-link').first().click();
        const action=page.locator('.profile-summary .action-bar a').first();
        await action.waitFor();
        assert.equal(await action.evaluate(el=>getComputedStyle(el).color),'rgb(255, 255, 255)','Profile action should have white text on the primary background');
        const profileTitle=page.locator('.profile-summary .entry-fields a');
        assert.equal(await profileTitle.innerText(),longTitle);
        assert.equal(await profileTitle.getAttribute('href'),'./?dataset=demo&revision=7&work=p1');
        await profileTitle.press('Enter');
        await page.locator('.detail-title').waitFor();
        assert.equal(await page.locator('.detail-title').innerText(),paper.title);
      }
    }
    // Registered institutions and the affiliations printed on papers are distinct.
    const institutions=home+'directory.html?view=institutions&dataset=demo';
    await page.goto(institutions);
    const empty=page.locator('.directory-empty');
    await empty.getByText('No registered institutions yet').waitFor();
    await empty.getByRole('button',{name:'Reload'}).click();
    await empty.getByRole('link',{name:'Browse scholars'}).click();
    await page.locator('.entry-affiliation').first().waitFor();
    assert.equal(new URL(page.url()).searchParams.get('dataset'),'demo');
    await page.goto(institutions);
    const institution='University A & Lab B';
    await page.locator('input[name=q]').fill(institution);
    await page.locator('input[name=q]').press('Enter');
    await empty.getByText('No institutions match').waitFor();
    await verify('institution search without matches');
    await empty.getByRole('link',{name:'Papers by affiliation'}).click();
    await page.locator('article[data-work-id]').first().waitFor();
    assert.equal(await page.locator('#search-by').inputValue(),'sourceInstitution');
    assert.equal(await page.locator('.query-label input').inputValue(),institution);
    assert.equal(new URL(page.url()).searchParams.get('dataset'),'demo');
    await page.goto(institutions+'&state=disabled');
    await empty.getByRole('link',{name:'Clear filters'}).click();
    await empty.getByText('No registered institutions yet').waitFor();
    assert.equal(new URL(page.url()).searchParams.has('state'),false);
    const scholars=fixtures['/api/scholars'];
    fixtures['/api/scholars']={revision:7,page:0,items:[],total:0};
    await page.goto(home+'directory.html?view=scholars&dataset=demo');
    await empty.getByText('No scholars in the demo catalog').waitFor();
    await verify('empty demo directory');
    fixtures['/api/scholars']=scholars;
    await empty.getByRole('link',{name:'Browse live scholars'}).click();
    await page.locator('.entry-affiliation').first().waitFor();
    assert.equal(new URL(page.url()).searchParams.get('dataset'),'real');
    // The production catalog is too large for a full graph and has no demo scholars.
    const graphPage = home + 'directory.html?view=network';
    const queries = [];
    await page.route('**/api/graph?*',route=>{
      const scope = new URL(route.request().url()).searchParams;
      queries.push(scope);
      if (scope.get('dataset') === 'demo') return route.fulfill({json:{...graph,nodes:[],edges:[],metrics:{totalPapers:0}}});
      if (scope.get('q') === 'broad') return route.fulfill({status:422,json:{code:'GRAPH_LIMIT',message:'Too many scholars'}});
      if (scope.get('from') === '2026') return route.fulfill({status:503,json:{message:'Request timed out'}});
      return route.fulfill({json:{...graph,dataset:'real'}});
    });
    await page.goto(graphPage);
    await page.locator('canvas').waitFor();
    assert.equal(queries.at(-1).get('from'),'2021');
    assert.equal(queries.at(-1).get('to'),'2021');
    await verify('real network example');
    await page.goto(graphPage+'&q=broad&revision=7');
    const restore = page.getByRole('link',{name:/2021/});
    await restore.waitFor();
    assert.equal(queries.at(-1).get('revision'),'7');
    assert.equal(queries.at(-1).get('from'),null);
    assert.equal(await page.locator('canvas').count(),0);
    await verify('network limit');
    await restore.click();
    await page.locator('canvas').waitFor();
    await page.goto(graphPage+'&from=2026&to=2026');
    await restore.waitFor();
    assert.equal(queries.at(-1).get('to'),'2026');
    assert.equal(await page.locator('canvas').count(),0);
    await page.goto(graphPage+'&dataset=demo');
    await restore.waitFor();
    assert.equal(await page.locator('.network-path').count(),0);
    await restore.click();
    await page.locator('canvas').waitFor();
    assert.equal(queries.at(-1).get('dataset'),'real');
    assert.deepEqual(errors,[]);
    console.log('PASS English catalog, intent, paper, statistics, directory, institutions, graph and DOI lookup');
  } finally {await browser.close()}
}
audit().catch(e=>{console.error(e);process.exitCode=1});
