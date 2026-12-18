// The workspace owns its session. Public pages only read the active tab's profile.
(() => {
  'use strict';
  const login = document.querySelector('.header-inner .workspace-link');
  if (!login) return;
  // Keep the short primary navigation visible. Group the other destinations by task.
  const services = document.createElement('button');
  services.type = 'button';
  services.className = 'service-trigger';
  services.setAttribute('aria-label','全部功能');
  services.title = '全部功能';
  const label = document.createElement('span');
  label.textContent = '全部功能';
  services.append(label);
  document.querySelector('.header-inner .brand').after(services);
  const directory = document.createElement('nav');
  directory.setAttribute('aria-label','全部功能');
  directory.id = 'service-menu';
  directory.popover = 'auto';
  services.popoverTargetElement = directory;
  document.body.append(directory);
  for (const [title,entries] of [
    ['查找与阅读',[
      ['论文检索','./?type=PAPER'],['专题书单','lists.html'],
      ['论文研读','study.html'],['论文全文申请与回复','relations.html?view=requests']
    ]],
    ['学者与交流',[
      ['学者目录','directory.html?view=scholars'],['机构目录','directory.html?view=institutions'],
      ['共著网络','directory.html?view=network'],['学术问答','community.html?forum=1']
    ]],
    ['科研协作',[
      ['课题组','community.html?teams=1'],['社区动态','community.html?feed=1'],
      ['成果关联申请与审核','relations.html?view=desk'],['研究报表','relations.html?view=report']
    ]]
  ]) {
    const section = document.createElement('section');
    const heading = document.createElement('h2');
    heading.textContent = title;
    section.append(heading);
    for (const [name,href] of entries) {
      const link = document.createElement('a');
      link.textContent = name;
      link.href = href;
      section.append(link);
    }
    directory.append(section);
  }
  directory.addEventListener('beforetoggle',event=>{
    if (event.newState !== 'open') return;
    const dataset = new URLSearchParams(location.search).get('dataset') || new URL(login.href).searchParams.get('dataset');
    for (const link of directory.querySelectorAll('a')) {
      const url = new URL(link.href);
      if (dataset==='demo') url.searchParams.set('dataset','demo');
      else url.searchParams.delete('dataset');
      link.href = url;
    }
    const rect = services.getBoundingClientRect();
    const rail = matchMedia('(min-width:1100px)').matches;
    directory.style.left = rail ? document.querySelector('.site-header').offsetWidth + 10 + 'px' : 'max(10px, (100vw - 650px) / 2)';
    directory.style.top = Math.max(8,Math.min(rail?rect.top:rect.bottom+8,innerHeight-320))+'px';
  });
  directory.addEventListener('click',event=>{
    if (event.target.closest('a')) directory.hidePopover();
  });
  window.addEventListener('resize',()=>{
    if (directory.matches(':popover-open')) directory.hidePopover();
  });

  const trigger = document.createElement('button');
  trigger.type = 'button';
  trigger.className = 'account-trigger';
  trigger.translate = false;
  trigger.hidden = true;
  login.after(trigger);

  const menu = document.createElement('div');
  menu.id = 'account-menu';
  menu.popover = 'auto';
  trigger.popoverTargetElement = menu;
  document.body.append(menu);
  for (const [route,label] of [
    ['workspace','个人工作台'], ['admin','管理后台'], ['profile','个人资料'], ['library','我的收藏'],
    ['reading','阅读记录'], ['searches','检索历史'], ['privacy','账号与隐私']
  ]) {
    const link = document.createElement('a');
    link.textContent = label;
    link.dataset.routeName = route;
    menu.append(link);
  }
  function position() {
    const box = trigger.getBoundingClientRect();
    const left = Math.min(box.left, innerWidth - menu.offsetWidth - 10);
    menu.style.left = Math.max(10, left) + 'px';
    menu.style.top = Math.max(8,Math.min(box.bottom + 6, innerHeight - menu.offsetHeight - 8)) + 'px';
  }
  menu.addEventListener('beforetoggle', event => {
    if (event.newState !== 'open') return;
    for (const link of menu.children) {
      const url = new URL(login.href);
      url.hash = link.dataset.routeName;
      link.href = url;
    }
    requestAnimationFrame(position);
  });
  menu.addEventListener('click', event => {
    if (event.target.closest('a')) menu.hidePopover();
  });
  window.addEventListener('resize', () => { if (menu.matches(':popover-open')) position(); });
  document.addEventListener('scroll', () => { if (menu.matches(':popover-open')) menu.hidePopover(); }, true);

  function update(profile) {
    const name = profile?.username || profile?.displayName;
    if (menu.matches(':popover-open')) menu.hidePopover();
    trigger.textContent = name || '';
    trigger.title = name || '';
    menu.querySelector('[data-route-name=admin]').hidden = profile?.role !== 'ADMIN';
    trigger.hidden = !name;
    login.hidden = !!name;
  }
  if (document.querySelector('#workspace-panel') && location.hash !== '#card') {
    document.addEventListener('academic:identity', event => update(event.detail));
    return;
  }
  async function identify() {
    update(null);
    try {
      const token = sessionStorage.getItem('academic-workspace-session');
      if (!token) return;
      const response = await fetch('/api/auth/me', {
        headers:{Authorization:'Bearer ' + token}, credentials:'omit', redirect:'error', cache:'no-store'
      });
      const profile = response.ok ? await response.json() : null;
      if (sessionStorage.getItem('academic-workspace-session') === token) update(profile);
    } catch { /* Keep the login link available when the profile cannot be verified. */ }
  }
  window.addEventListener('pageshow', event => { if (event.persisted) identify(); });
  identify();
})();
