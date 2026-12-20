// Local fixtures only. Run from the checkout with Playwright and Chromium installed.
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const {chromium} = require('playwright');
const {build, citation, workbook} = require('../frontend/web/paper-tools.js');

async function run() {
  const work = {id:'w1',type:'PAPER',year:2026,doi:'10.5555/abc',title:'Graph & 分析',
    contributors:[{name:'Alex Wilson'},{name:'杨一'}],venue:'Lab',details:{volume:3,issue:2,pages:'1-9'},
    simulated:false,lifecycleState:'ACTIVE',oaStatus:'OPEN',paperAccess:{oaPdfUrl:'https://example.org/fixture.pdf'}};
  assert.match(citation(work,'apa'),/Wilson, A\.|Wilson, A,/);
  assert.match(citation(work,'gb'),/\[1\].*分析\[J\]\. Lab, 2026, 3\(2\): 1-9/);
  assert.ok(citation(work,'bib').includes('Graph \\& 分析'));
  assert.match(citation(work,'ris'),/AU  - Alex Wilson\r\nAU  - 杨一/);
  const denning = {type:'PAPER',title:'An Intrusion-Detection Model',contributors:[{name:'D.E. Denning'}],
    year:1987,doi:'10.1109/tse.1987.232894',venue:'IEEE Transactions on Software Engineering',
    details:{sourceType:'journal-article',volume:'SE-13',issue:'2',pages:'222-232'}};
  const expected = 'Denning, D. E. (1987). An Intrusion-Detection Model. IEEE Transactions on Software Engineering, SE-13(2), 222-232. https://doi.org/10.1109/tse.1987.232894';
  assert.equal(citation(denning,'apa'),expected);
  assert.ok((await build([denning,work],'apa').text()).startsWith(expected+'\r\n\r\nWilson, A., & 杨一'));
  for(const name of ['D. E. Denning','Denning, D.E.','Dorothy E. Denning','D.E Denning'])
    assert.equal(citation({...denning,contributors:[{name}]},'apa'),expected);
  const team = ['L.S. Nyland','Jean-Pierre Martin','M.-L. Li','J.P.R. Singh'].map(name=>({name}));
  assert.ok(citation({...work,contributors:team},'apa').startsWith('Nyland, L. S., Martin, J.-P., Li, M.-L., & Singh, J. P. R. '));
  for (const fmt of ['gb','bib','ris','csv']) assert.ok((await build([denning],fmt).text()).includes('D.E. Denning'));
  const ease = {type:'PAPER',year:2024,doi:'10.1145/3661167.3661281',
    title:'Software Vulnerability Prediction in Low-Resource Languages: An Empirical Study of CodeBERT and ChatGPT',
    venue:'International Conference on Evaluation and Assessment in Software Engineering (EASE)',
    details:{pages:'679–685',sourceType:'conference-paper'}};
  assert.equal(citation(ease,'gb'),'[1] '+ease.title+'[C]//'+ease.venue+', 2024: 679–685. DOI: '+ease.doi+'.');
  const proceedings = {...work,venue:'EASE',details:{sourceType:'proceedings-article'}};
  assert.match(citation(proceedings,'gb'),/\[C\]\/\/EASE, 2026\./);
  assert.match(citation(proceedings,'bib'),/^@inproceedings\{[\s\S]+booktitle = \{EASE\}/);
  assert.match(citation(proceedings,'ris'),/^TY  - CPAPER\r\n[\s\S]+T2  - EASE/);
  assert.match(citation({...proceedings,venue:null},'gb'),/\[C\]\. 2026\./);
  assert.match(citation({...ease,details:{}},'gb'),/\[C\]\/\//);
  assert.match(citation({...work,venue:'软件工程学术会议论文集'},'gb'),/\[C\]\/\//);
  assert.match(citation({...work,venue:'Proceedings of the ACM on Software Engineering'},'gb'),/\[J\]/);
  const journal = {...ease,details:{sourceType:'journal-article'}};
  assert.match(citation(journal,'bib'),/^@article\{[\s\S]+journal = /);
  assert.match(citation(journal,'ris'),/^TY  - JOUR\r\n/);
  const batch = await build([journal,ease,{...ease,type:'PATENT'}],'gb').text();
  assert.match(batch,/\[1\] .+\[J\]\.[\s\S]+\[2\] .+\[C\]\/\/[\s\S]+\[3\] .+\[P\]\./);
  const versioned={...work,revision:12,contentRevision:7,primarySourceName:'Catalog A',sourceKey:'origin-47'};
  for(const fmt of ['csv','xlsx','bib','ris','apa','gb']){
    const exported=await build([versioned],fmt).text();
    for(const value of ['Catalog A','origin-47','12','7'])assert.ok(exported.includes(value),fmt+' '+value);
  }
  const mixed=await workbook([['meta',1],Array(28).fill('a')]).text();
  assert.ok(mixed.includes('ref="A1:AB2"') && mixed.includes('<c r="AB2"'));
  assert.match(await build([{...work,title:'   =1+1,"hi"'}],'csv').text(),/"'=1\+1,""hi"""/);
  const browser = await chromium.launch({executablePath:process.env.CHROMIUM_PATH || undefined});
  try {
    const page = await browser.newPage({viewport:{width:390,height:844}});
    const errors = [], events = [];
    page.setDefaultTimeout(6000);
    page.on('pageerror', e => errors.push(e.message));
    const home = 'http://127.0.0.1/api/web/';
    let blocked = false, oversized = false;
    const retries = [];
    await page.route('**/*', async route => {
      const req = route.request();
      const url = new URL(req.url());
      if (url.origin === 'https://example.org') {
        if (blocked) return route.abort();
        return route.fulfill({headers:{'access-control-allow-origin':'*'},contentType:'application/pdf',body:'%PDF-1.5\n%%EOF'});
      }
      const p = url.pathname;
      if (p.startsWith('/api/web/')) return route.fulfill({path:path.join(__dirname,'../frontend/web',p.slice(9)||'index.html')});
      if (p === '/api/trends') return route.fulfill({json:{downloads:[],keywords:[],minSearchClients:3,vocabulary:[]}});
      if (p === '/api/trends/download') {
        events.push(req.postDataJSON());
        return route.fulfill({status:204});
      }
      if (p === '/api/works') return route.fulfill({json:{revision:3,dataset:'real',size:10,page:0,total:2,
        items:[work,{...work,id:'w2',title:'Excluded second title'}]}});
      if (p === '/api/works/w1') return route.fulfill({json:{...work,revision:3,contentRevision:2,
        paperAccess:{oaPdfUrl:'https://example.org/fixture.pdf',downloadSupported:true}}});
      if (p === '/api/works/w1/open-pdf') {
        retries.push(url.search);
        if (oversized) return route.fulfill({status:413});
        return route.fulfill({contentType:'application/pdf',body:'%PDF-1.5\n%%EOF'});
      }
      if (p === '/api/works/selection') return route.fulfill({json:[work]});
      if (p.endsWith('/connections')) return route.fulfill({json:{citing:[{id:'w2',title:'Citing article'}],related:[]}});
      return route.abort();
    });
    await page.goto(home);
    await page.locator('.choose-work').first().check();
    await page.locator('.batch-tools select').selectOption('csv');
    const [csv] = await Promise.all([page.waitForEvent('download'),page.locator('.batch-tools .export-bar button').click()]);
    const data = await fs.readFile(await csv.path(),'utf8');
    assert.ok(data.includes(work.title) && !data.includes('Excluded second title'));
    await page.locator('.result-link').first().click();
    await page.getByText('Citing article').waitFor();
    assert.deepEqual(events,[]);
    const save = page.getByRole('button',{name:'下载 PDF'});
    const [pdf] = await Promise.all([page.waitForEvent('download'),save.click()]);
    assert.equal(pdf.suggestedFilename(),work.title + '.pdf');
    await page.waitForFunction(()=>document.querySelector('.download-status').textContent.includes('已交给'));
    assert.deepEqual(retries,[]);
    blocked = true;
    const [retry] = await Promise.all([page.waitForEvent('download'),save.click()]);
    assert.equal(retry.suggestedFilename(),work.title + '.pdf');
    assert.deepEqual(retries,['?contentRevision=2']);
    oversized = true;
    await save.click();
    await page.getByRole('link',{name:'来源阅读页'}).waitFor();
    assert.match(await page.locator('.download-status').innerText(),/8 MiB/);
    assert.deepEqual(events,[{workId:'w1'},{workId:'w1'}]);
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),true);
    // Exercise the real supplement editor with both an empty and a previously saved claim.
    const captures = await page.evaluate(async () => {
      const {renderSpecialForm} = await import('./special-claims.js');
      const results = [];
      for (const edit of [false,true]) {
        const host = document.createElement('section');
        document.body.replaceChildren(host);
        const claim = edit ? {id:'c',version:3,supplement:{work:{
          type:'PATENT',identifierType:'application_number',details:{grantEvidence:'旧依据',applicants:['原申请人']}
        }}} : undefined;
        await renderSpecialForm('SUPPLEMENT',host,{claim,onCreated(){},request: async (url,config) => {
          if (!config) return {institutions:[]};
          results.push(config.body);
          return {};
        }});
        const form = host.querySelector('form'), c = form.elements;
        if (edit && c.grantEvidence.value !== '旧依据') throw Error('草稿载入失败');
        const change = type => {c.type.value = type; c.type.dispatchEvent(new Event('change'));};
        c.grantEvidence.value = '新依据';
        c.applicants.value = '甲\n乙';
        c.date.value = '2025-06';
        change('AWARD');
        c.awardName.value = '奖项 A';
        change('PROJECT');
        c.projectCategory.value = '项目 B';
        change('AWARD');
        if (c.awardName.value !== '奖项 A') throw Error('类型字段丢失');
        change('PATENT');
        c.people.value = '甲';
        await form.onsubmit({preventDefault(){}});
      }
      return results;
    });
    assert.equal(captures.length,2);
    for (const {work:w} of [captures[0],captures[1].details]) {
      assert.equal(w.type,'PATENT');
      assert.equal(w.date,'2025-06');
      assert.deepEqual(w.details,{grantEvidence:'新依据',applicants:['甲','乙']});
    }
    assert.deepEqual(errors,[]);
    console.log('PASS citations, selected export, OA PDF and fallback, related papers, new and edited claim drafts');
  } finally { await browser.close(); }
}
run().catch(error => { console.error(error); process.exitCode = 1; });
