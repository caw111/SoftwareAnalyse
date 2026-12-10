import { mountWorkspace } from './claims.js';

const auth = document.querySelector('#auth-panel');
const workspace = document.querySelector('#workspace-panel');
const content = document.querySelector('#workspace-content');
const loginForm = document.querySelector('#login-form');
const registerForm = document.querySelector('#register-form');
const authMessage = document.querySelector('#auth-message');
const workspaceMessage = document.querySelector('#workspace-message');
const logout = document.querySelector('#logout');
const roleNames = { USER: '普通用户', RESEARCHER: '科研人员', ADMIN: '管理员' };
const sessionKey = 'academic-workspace-session';
const cookieRoutes = new Set(['/api/auth/login', '/api/auth/restore', '/api/auth/logout']);
const tabStorage = (() => {
  try { return window.sessionStorage; } catch { return null; }
})();
const catalogState = tabStorage?.getItem('academic-catalog-resume');
if (catalogState?.startsWith('?')) document.querySelector('a.public-link').href = './' + catalogState;
let token = '';
let user = null;
let destroyWorkspace;
let authAttempt;

function showAuthForm() {
  if (user) return;
  authAttempt?.abort();
  const registration = location.hash === '#register';
  document.querySelector('#auth-heading').textContent = registration ? '注册账号' : '登录工作台';
  document.querySelector('#auth-intro').textContent = registration
    ? '注册后即可登录工作台，申请科研人员身份。'
    : '登录后可提交申请，并查看办理进度。';
  loginForm.hidden = registration;
  registerForm.hidden = !registration;
  document.querySelector('#login-tab').removeAttribute('aria-current');
  document.querySelector('#register-tab').removeAttribute('aria-current');
  document.querySelector(registration ? '#register-tab' : '#login-tab').setAttribute('aria-current', 'page');
  for (const form of [loginForm, registerForm]) {
    form.elements.password.value = '';
    form.querySelector('button').disabled = false;
  }
  authMessage.textContent = '';
}

function clearSession(message) {
  tabStorage?.removeItem(sessionKey);
  token = '';
  user = null;
  destroyWorkspace?.();
  destroyWorkspace = null;
  content.replaceChildren();
  workspace.hidden = true;
  workspaceMessage.textContent = '';
  document.querySelector('#workspace-user').textContent = '';
  auth.hidden = false;
  history.replaceState(null, '', '#login');
  showAuthForm();
  authMessage.textContent = message;
  document.querySelector('#login-name').focus();
}

async function request(path, { method = 'GET', body, signal, recovering = false } = {}) {
  const url = new URL(path, location.origin);
  if (url.origin !== location.origin || !url.pathname.startsWith('/api/')) {
    throw new Error('无效的接口地址');
  }
  const sessionToken = token;
  const headers = { Accept: 'application/json' };
  if (sessionToken) headers.Authorization = 'Bearer ' + sessionToken;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  let response;
  try {
    response = await fetch(url, {
      method, headers, signal, body: JSON.stringify(body),
      credentials: cookieRoutes.has(url.pathname) ? 'same-origin' : 'omit',
      redirect: 'error', cache: 'no-store'
    });
  } catch (error) {
    if (error.name === 'AbortError') throw error;
    throw new Error('无法连接服务，请检查网络后重试。');
  }
  const data = await response.json().catch(() => null);
  if (sessionToken && sessionToken !== token) throw new DOMException('会话已结束', 'AbortError');
  if (!response.ok) {
    if (response.status === 401 && sessionToken && !recovering) {
      clearSession('登录已过期，请重新登录。');
      if (url.pathname !== '/api/auth/logout') void restoreSession('登录已过期，请重新登录。');
    }
    const error = new Error(data?.message || '请求未完成（HTTP ' + response.status + '）');
    error.status = response.status;
    error.code = data?.code;
    throw error;
  }
  if (data === null && response.status !== 204) throw new Error('服务返回了无法识别的数据，请稍后重试。');
  return data;
}

function renderIdentity() {
  document.querySelector('#workspace-user').textContent =
    (user.displayName || user.username) + ' · ' + (roleNames[user.role] || user.role);
}

async function refreshUser() {
  const profile = await request('/api/auth/me');
  Object.assign(user, profile);
  renderIdentity();
  return user;
}

function enterWorkspace(result) {
  if (!result?.token || !result.user?.id) throw new Error('登录响应缺少账号信息，请重试。');
  token = result.token;
  try { tabStorage?.setItem(sessionKey, token); } catch { /* Keep the current page session if storage is full. */ }
  user = result.user;
  auth.hidden = true;
  workspace.hidden = false;
  renderIdentity();
  destroyWorkspace = mountWorkspace(content, { user, request, refreshUser });
  document.querySelector('#workspace-title').focus();
}

async function restoreSession(expiredMessage = '') {
  if (location.hash === '#register' && !tabStorage?.getItem(sessionKey)) {
    showAuthForm();
    return;
  }
  token = tabStorage?.getItem(sessionKey) || '';
  auth.hidden = true;
  try {
    if (token) {
      try {
        const profile = await request('/api/auth/me', { recovering:true });
        enterWorkspace({ token, user:profile });
        return;
      } catch (error) {
        if (error.status !== 401) throw error;
        tabStorage?.removeItem(sessionKey);
        token = '';
        expiredMessage = '登录已过期，请重新登录。';
      }
    }
    const restored = await request('/api/auth/restore', { method:'POST', body:{}, recovering:true });
    if (restored) {
      enterWorkspace(restored);
      return;
    }
  } catch (error) {
    token = '';
    expiredMessage = error.message;
  }
  auth.hidden = false;
  showAuthForm();
  authMessage.textContent = expiredMessage;
}

async function submit(event) {
  event.preventDefault();
  const form = event.currentTarget;
  const registration = form === registerForm;
  const body = { username: form.elements.username.value.trim(), password: form.elements.password.value };
  if (registration) body.displayName = form.elements.displayName.value.trim();
  else body.remember = form.elements.remember.checked;
  authAttempt?.abort();
  const attempt = new AbortController();
  authAttempt = attempt;
  form.querySelector('button').disabled = true;
  authMessage.textContent = registration ? '正在注册…' : '正在登录…';
  try {
    const result = await request(registration ? '/api/auth/register' : '/api/auth/login', {
      method: 'POST', body, signal: attempt.signal
    });
    if (attempt.signal.aborted) return;
    form.reset();
    if (registration) {
      history.replaceState(null, '', '#login');
      showAuthForm();
      loginForm.elements.username.value = body.username;
      authMessage.textContent = '注册成功，请使用刚设置的密码登录。';
      loginForm.elements.password.focus();
    } else {
      enterWorkspace(result);
    }
  } catch (error) {
    if (!attempt.signal.aborted) authMessage.textContent = error.message;
  } finally {
    if (attempt === authAttempt) form.querySelector('button').disabled = false;
  }
}

logout.addEventListener('click', async () => {
  logout.disabled = true;
  workspaceMessage.textContent = '正在退出…';
  try {
    await request('/api/auth/logout', { method: 'POST', body: {} });
    clearSession('已退出登录。');
  } catch (error) {
    if (user) workspaceMessage.textContent = error.message;
  } finally {
    logout.disabled = false;
  }
});

loginForm.addEventListener('submit', submit);
registerForm.addEventListener('submit', submit);
window.addEventListener('hashchange', () => {
  if (['', '#login', '#register'].includes(location.hash)) showAuthForm();
});
window.addEventListener('pageshow', event => {
  if (event.persisted) location.reload();
});
restoreSession();
