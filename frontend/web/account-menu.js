// The workspace owns its session. Public pages only read the active tab's profile.
(() => {
  'use strict';
  const login = document.querySelector('.header-inner .workspace-link');
  if (!login) return;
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
    ['workspace','个人工作台'], ['profile','个人资料'], ['library','我的收藏'],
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
