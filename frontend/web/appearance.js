// Apply the saved palette before the first paint, independently of the deferred UI.
const displaySettings = (() => {
  'use strict';
  const storageKey = 'academic-display-v1';
  const systemTheme = matchMedia('(prefers-color-scheme: light)');
  function read() {
    let saved;
    try { saved = JSON.parse(localStorage.getItem(storageKey)); } catch { /* Use the site defaults. */ }
    return {
      language: saved?.language === 'en' ? 'en' : 'zh-CN',
      appearance: ['dark','light','auto'].includes(saved?.appearance) ? saved.appearance : 'light'
    };
  }
  function apply(appearance) {
    document.documentElement.dataset.appearance = appearance === 'auto' ? (systemTheme.matches ? 'light' : 'dark') : appearance;
  }
  apply(read().appearance);
  return {storageKey, systemTheme, read, apply};
})();
