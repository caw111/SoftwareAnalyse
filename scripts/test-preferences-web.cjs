// For a disposable local APP_DEMO instance. Logins below are limited to the local demo roles.
const {chromium} = require('playwright');
const assert = require('node:assert/strict');
// Hold the deferred controls back, as on a cold load. CSS must already fit the rail.
async function checkInitialHeader(page, base, appearance) {
  let release;
  const pending = new Promise(resolve => { release = resolve; });
  const pause = async route => { await pending; await route.continue(); };
  await page.route('**/preferences.js', pause);
  const measure = () => page.locator('.header-inner').evaluate(header => {
    const rail = header.closest('header').getBoundingClientRect();
    return [...header.querySelectorAll('.brand,nav a')].map(el => {
      const box = el.getBoundingClientRect();
      return {top:box.top, bottom:box.bottom, height:box.height, inside:box.left>=rail.left && box.right<=rail.right+1};
    });
  });
  let initial;
  try {
    await page.goto(new URL('account.html?dataset=demo',base).href,{waitUntil:'commit'});
    await page.locator('#account-main > .loading-state').waitFor();
    await page.waitForFunction(() => document.querySelector('link[href="preferences.css"]')?.sheet != null);
    assert.equal(await page.locator('.pref-tools').count(),0);
    assert.equal(await page.locator('html').getAttribute('data-appearance'),appearance);
    initial = await measure();
    assert.equal(initial.length,5);
    assert.ok(initial.every((row,i) => row.inside && row.height<60 && (!i || row.top>=initial[i-1].bottom)), JSON.stringify(initial));
  } finally {
    release();
  }
  await page.locator('.service-trigger').waitFor();
  await page.unroute('**/preferences.js',pause);
  const ready = await measure();
  assert.ok(initial.every((row,i) => Math.abs(row.top-ready[i].top)<1));
}
async function exercisePreferences(browser, base) {
  const url = new URL(base);
  assert.ok(url.protocol === 'http:' && ['localhost','127.0.0.1'].includes(url.hostname));
  const context = await browser.newContext({viewport:{width:1250,height:830}});
  const page = await context.newPage();
  const errors = [];
  page.setDefaultTimeout(7000);
  page.on('pageerror', error => errors.push(error.message));
  const change = async (key, option) => {
    const button = page.locator('.pref-trigger');
    if (!await page.locator('.pref-panel').isVisible()) await button.click();
    await page.locator('.pref-panel [data-'+key+'="'+option+'"]').click();
  };
  const dismiss = async () => {
    await page.keyboard.press('Escape');
    assert.ok(await page.locator('.pref-panel').isHidden());
    assert.ok(await page.locator('.pref-trigger:focus').count());
  };
  const size = async name => {
    const widths = [1250,1024,966,901,801,800,390,320];
    for (const width of widths) {
      await page.setViewportSize({width,height:830});
      const bounds = await page.evaluate(() => {
        const header = document.querySelector('.header-inner').getBoundingClientRect();
        const prefs = document.querySelector('.pref-trigger').getBoundingClientRect();
        if (document.querySelector('#workspace-panel.in-console:not([hidden])')) {
          const bar=document.querySelector('.workspace-heading').getBoundingClientRect();
          const title=document.querySelector('#workspace-title').getBoundingClientRect();
          return {overflow:document.documentElement.scrollWidth-innerWidth,out:prefs.right-bar.right,
            aligned:prefs.width>0&&prefs.left>title.right&&Math.abs(title.y+title.height/2-prefs.y-prefs.height/2)<5};
        }
        const brand = document.querySelector('.brand').getBoundingClientRect();
        const rail = innerWidth >= 1100;
        const main = document.querySelector('main').getBoundingClientRect();
        return {overflow:document.documentElement.scrollWidth-innerWidth, out:prefs.right-header.right,
          aligned:rail ? header.right <= main.left && prefs.top > brand.bottom
            : header.height < 82 && Math.abs(brand.y+brand.height/2-prefs.y-prefs.height/2)<5};
      });
      assert.ok(bounds.aligned && bounds.out<1 && bounds.overflow<=1,
        [name,width,JSON.stringify(bounds)].join(' '));
      if (name==='search') {
        const services=page.getByRole('button',{name:'All features'});
        await services.click();
        const menu=page.locator('#service-menu');
        assert.equal(await menu.getByRole('link').count(),12);
        assert.equal(await menu.locator('a[href*="dataset=demo"]').count(),12);
        assert.ok(await menu.evaluate(el=>el.getBoundingClientRect().right<=innerWidth && el.scrollWidth<=el.clientWidth+1));
        if (process.env.WORKSPACE_SHOTS && [1250,320].includes(width))
          await page.screenshot({animations:'disabled',path:process.env.WORKSPACE_SHOTS+'/services-'+width+'.png'});
        await page.keyboard.press('Escape');
        assert.ok(await menu.isHidden());
      }
      if (process.env.WORKSPACE_SHOTS && [1250,320].includes(width)) {
        await page.screenshot({animations:'disabled',path:process.env.WORKSPACE_SHOTS+'/pref-'+name+'-'+width+'.png'});
      }
    }
    await page.setViewportSize({width:1250,height:830});
  };
  try {
    await checkInitialHeader(page,base,'light');
    await page.evaluate(()=>localStorage.setItem('academic-display-v1',JSON.stringify({appearance:'dark'})));
    await checkInitialHeader(page,base,'dark');
    await page.evaluate(()=>localStorage.removeItem('academic-display-v1'));
    await page.goto(new URL('?dataset=demo', base).href);
    const q = page.locator('.query-label input');
    const select = page.locator('select[name=type]');
    await page.locator('.result-card').first().waitFor();
    assert.equal(await page.locator('html').getAttribute('data-appearance'), 'light');
    await q.fill('藏品 & My research');
    await select.selectOption('PAPER');
    const paper = await page.locator('.result-title').first().textContent();
    await page.locator('.pref-trigger').focus();
    await page.keyboard.press('Enter');
    await change('language','en');
    await change('theme','light');
    await dismiss();
    assert.equal(await q.inputValue(),'藏品 & My research');
    assert.equal(await select.inputValue(),'PAPER');
    assert.equal(await page.locator('.result-title').first().textContent(),paper);
    assert.equal(await page.locator('.search-line .primary-button').innerText(),'Search');
    await size('search');
    await page.locator('#advanced-search > summary').click();
    const author = page.locator('#search-form input[name=author]');
    await author.fill('张三');
    await change('theme','auto');
    await page.emulateMedia({colorScheme:'dark'});
    await page.locator('html[data-appearance=dark]').waitFor();
    await page.emulateMedia({colorScheme:'light'});
    await page.locator('html[data-appearance=light]').waitFor();
    await change('language','zh-CN');
    await dismiss();
    assert.equal(await author.inputValue(),'张三');
    assert.equal(await q.inputValue(),'藏品 & My research');
    assert.equal(await page.locator('.search-line .primary-button').innerText(),'检索');
    await change('language','en');
    await dismiss();
    await page.locator('#advanced-search > summary').click();
    await page.locator('.result-title a').first().click();
    await page.locator('#detail .library-favorite').waitFor();
    assert.equal(await page.locator('#detail .library-favorite').innerText(),'Sign in to save');
    await size('detail');
    await page.goto(new URL('account.html?dataset=demo',base).href);
    await page.locator('html[lang=en][data-appearance=light]').waitFor();
    const name = page.locator('#login-name'), password = page.locator('#login-password');
    await name.fill('reader');
    await password.fill('DemoPass2026!');
    await change('theme','dark');
    await change('language','zh-CN');
    await change('theme','light');
    await change('language','en');
    await dismiss();
    assert.equal(await name.inputValue(), 'reader');
    assert.equal(await password.inputValue(),'DemoPass2026!');
    await size('login');
    await page.getByRole('button',{name:'Sign in',exact:true}).click();
    await page.locator('#workspace-panel').waitFor();
    await page.locator('[data-desk=library]').click();
    await page.locator('#workspace-content .desk-panel').first().waitFor();
    await size('library');
    await page.goto(new URL('lists.html?dataset=demo',base).href);
    await page.locator('.hub-intro h1').waitFor();
    await size('lists');
    await page.goto(new URL('account.html?dataset=demo',base).href);
    await page.locator('#logout').click();
    await name.fill('admin');
    await password.fill('DemoPass2026!');
    await page.getByRole('button',{name:'Sign in',exact:true}).click();
    await page.getByRole('heading',{name:'Admin console'}).waitFor();
    await size('admin');
    await page.locator('#logout').click();
    await name.waitFor();
    assert.deepEqual(errors,[]);
    console.log('Display preferences passed: form state, cross-page language, theme, keyboard, mobile and role layouts.');
  } finally { await context.close(); }
}
module.exports = {exercisePreferences};
if (require.main === module) (async()=>{
  const browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH});
  try { await exercisePreferences(browser,process.argv[2]); }
  finally { await browser.close(); }
})().catch(error=>{console.error(error);process.exitCode=1;});
