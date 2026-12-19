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
    for (const link of menu.querySelectorAll('[data-route-name]')) {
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

  // Pending group invitations stay visible even when the inbox was read or muted.
  const invitationsLink = document.createElement('a');
  invitationsLink.className = 'invitations-link';
  invitationsLink.textContent = '课题组邀请';
  const alert = document.createElement('div');
  alert.className = 'team-invitation-alert';
  alert.setAttribute('role','status');
  document.querySelector('.site-header').after(alert);
  let session, pending, stream, reconnect, backoff, lastResult;
  let retryRead, readDelay = 1000;
  function showInvitations(items) {
    const result = JSON.stringify(items);
    if (lastResult === result) return;
    lastResult = result;
    alert.replaceChildren();
    invitationsLink.remove();
    // The groups page renders the decisions inline instead of a second link.
    const showLink = document.dispatchEvent(new CustomEvent('academic:team-invitations',{
      cancelable:true,detail:items
    }));
    trigger.classList.toggle('has-invitations',!!items?.length && showLink);
    if (!showLink || !items?.length) return;
    const link = document.createElement('a');
    const title = document.createElement('strong');
    title.textContent = '待处理的课题组邀请';
    const count = document.createElement('span');
    count.textContent = items.length;
    const open = document.createElement('b');
    open.textContent = '查看邀请';
    link.href = 'community.html?teams=1&dataset=' + items[0].dataset + '#team-invitations';
    link.append(title,count,open);
    alert.append(link);
    invitationsLink.href = link.href;
    menu.prepend(invitationsLink);
  }
  async function refreshInvitations() {
    if (!session || document.hidden) return;
    clearTimeout(retryRead);
    // An event arriving during a previous read must not get lost behind that response.
    pending?.abort();
    const token = session;
    const request = pending = new AbortController();
    try {
      const response = await fetch('/api/teams/invitations',{
        headers:{Authorization:'Bearer '+token},cache:'no-store',credentials:'omit',redirect:'error',
        signal:AbortSignal.any([request.signal,AbortSignal.timeout(15000)])
      });
      if (response.status === 401 && pending === request) {
        watchInvitations(null);
        return;
      }
      if (!response.ok) throw Error();
      const items = await response.json();
      if (!Array.isArray(items)) throw Error();
      if (pending === request && sessionStorage.getItem('academic-workspace-session') === token) {
        readDelay = 1000;
        showInvitations(items);
      }
    } catch {
      if (pending === request) {
        if (lastResult === undefined) showInvitations(null);
        retryRead = setTimeout(refreshInvitations,readDelay);
        readDelay = Math.min(readDelay*2,15000);
      }
    } finally {
      if (pending === request) pending = null;
    }
  }
  function stopStream() {
    clearTimeout(reconnect);
    clearTimeout(retryRead);
    stream?.abort();
    stream = null;
  }
  async function connectInvitations() {
    if (!session || document.hidden || stream) return;
    clearTimeout(reconnect);
    const connection = stream = new AbortController();
    let watchdog = setTimeout(()=>connection.abort(),5000);
    try {
      // Auth stays in the header. The stream only invalidates the authenticated snapshot.
      const response = await fetch('/api/teams/invitations/stream',{
        headers:{Authorization:'Bearer '+session,Accept:'text/event-stream, application/json'},
        cache:'no-store',credentials:'omit',redirect:'error',signal:connection.signal
      });
      if (stream !== connection) return;
      if (response.status === 401) {
        watchInvitations(null);
        return;
      }
      if (!response.ok || !response.headers.get('Content-Type')?.startsWith('text/event-stream')) return;
      const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
      let buffer = '';
      while (stream === connection) {
        const {value,done} = await reader.read();
        if (done || stream !== connection) break;
        clearTimeout(watchdog);
        watchdog = setTimeout(()=>connection.abort(),40000);
        buffer = (buffer+value).replaceAll('\r\n','\n');
        const end = buffer.lastIndexOf('\n\n');
        if (end<0) continue;
        // A ready event on every reconnect catches changes made while offline.
        // Comment-only heartbeats keep the proxy alive without querying the database.
        if (/^data:/m.test(buffer.slice(0,end))) {
          backoff = 1000;
          // Include the first ready event. Membership can change between loading a page
          // and opening the stream, even when the invitation list stays empty.
          document.dispatchEvent(new Event('academic:team-update'));
          refreshInvitations();
        }
        buffer = buffer.slice(end+2);
      }
    } catch { /* Reconnect below, including when a gateway drops an idle connection. */ }
    finally {
      clearTimeout(watchdog);
      connection.abort();
      if (stream === connection) {
        stream = null;
        refreshInvitations();
        reconnect = setTimeout(connectInvitations,backoff);
        backoff = Math.min(backoff*2,15000);
      }
    }
  }
  function watchInvitations(token) {
    if (token === session) return;
    stopStream();
    pending?.abort();
    pending = null;
    lastResult = undefined;
    session = token;
    alert.replaceChildren();
    invitationsLink.remove();
    trigger.classList.remove('has-invitations');
    backoff = readDelay = 1000;
    connectInvitations();
  }
  document.addEventListener('visibilitychange',()=>{
    if (document.hidden) stopStream();
    else connectInvitations();
  });
  window.addEventListener('offline',stopStream);
  window.addEventListener('online',connectInvitations);
  window.addEventListener('focus',refreshInvitations);
  window.addEventListener('pagehide',() => watchInvitations(null));

  function update(profile) {
    const name = profile?.username || profile?.displayName;
    if (menu.matches(':popover-open')) menu.hidePopover();
    trigger.textContent = name || '';
    trigger.title = name || '';
    menu.querySelector('[data-route-name=admin]').hidden = profile?.role !== 'ADMIN';
    trigger.hidden = !name;
    login.hidden = !!name;
    try { watchInvitations(name ? sessionStorage.getItem('academic-workspace-session') : null); }
    catch { watchInvitations(null); }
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
