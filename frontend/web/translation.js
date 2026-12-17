// Per-browser choices. The provider's language codes and labels come from the same catalog as server validation.
(() => {
  const endpoint = '/api/works/expansions';
  const key = 'academic-baidu-translation-v1';
  const auto = document.querySelector('#auto-translation');
  let saved = {};
  let catalog;
  try { saved = JSON.parse(localStorage.getItem(key)) || {}; } catch { /* Session only. */ }
  auto.checked = saved.auto !== false;
  auto.addEventListener('change', save);
  function save() {
    try { localStorage.setItem(key, JSON.stringify({auto:auto.checked, languages:saved.languages})); }
    catch { /* Keep choices in memory if storage is blocked. */ }
  }
  function languages(config) {
    const list = saved.languages;
    return Array.isArray(list) && list.length && list.length <= 4 && new Set(list).size === list.length
      && list.every(code => typeof code === 'string' && /^[a-z]{2,3}$/.test(code))
      ? list : config.defaultLanguages;
  }
  function node(tag, cls, text) {
    const item = document.createElement(tag);
    item.className = cls;
    if (text) item.textContent = text;
    if (tag === 'button') item.type = 'button';
    return item;
  }
  function label(item) {
    return document.documentElement.lang.startsWith('en') ? item.en : item.zh;
  }

  function choose(anchor, config, signal, apply) {
    const panel = node('dialog','translation-picker');
    panel.setAttribute('aria-labelledby','translation-heading');
    const header = node('div','translation-heading');
    const title = node('h3','','翻译目标语种');
    title.id = 'translation-heading';
    const close = node('button','translation-close');
    close.append(node('span','icon i-close'));
    close.setAttribute('aria-label','关闭');
    close.onclick = () => panel.close();
    header.append(title,close);
    const hint = node('p','translation-hint','可选 1–4 种，仅将检索关键词发送给百度翻译。');
    const selected = node('div','translation-chips');
    const input = node('input','translation-filter');
    input.type = 'search';
    input.placeholder = '搜索语种或代码';
    input.setAttribute('aria-label',input.placeholder);
    input.autofocus = true;
    const list = node('div','translation-options');
    list.setAttribute('role','group');
    list.setAttribute('aria-labelledby',title.id);
    const footer = node('div','translation-footer');
    const reset = node('button','translation-reset','恢复默认');
    const store = node('button','page-link','保存');
    const run = node('button','primary-button','保存并检索');
    footer.append(reset,store,run);
    panel.append(header,hint,selected,input,list,footer);
    document.body.append(panel);
    const dismiss = () => panel.close();
    signal.addEventListener('abort',dismiss,{once:true});
    panel.addEventListener('close',()=>{
      signal.removeEventListener('abort',dismiss);
      anchor.setAttribute('aria-expanded','false');
      panel.remove();
    },{once:true});
    panel.onclick = e => {
      const box = panel.getBoundingClientRect();
      if (e.target === panel && (e.clientX < box.left || e.clientX > box.right || e.clientY < box.top || e.clientY > box.bottom)) panel.close();
    };
    anchor.setAttribute('aria-expanded','true');
    list.textContent = '正在读取语种…';
    reset.disabled = store.disabled = run.disabled = true;
    panel.showModal();
    if (innerWidth > 660) {
      const box = anchor.closest('.translation-group').getBoundingClientRect();
      const top = box.bottom + 8;
      const height = panel.offsetHeight;
      panel.style.margin = '0';
      panel.style.left = Math.max(12,Math.min(box.left,innerWidth-panel.offsetWidth-16)) + 'px';
      panel.style.top = (top + height < innerHeight-12 ? top : Math.max(12,box.top-height-8)) + 'px';
    }
    async function load() {
      try {
        if (!catalog) {
          const response = await fetch(endpoint,{signal});
          if (!response.ok) throw new Error();
          const rows = await response.json();
          if (!Array.isArray(rows) || !rows.length) throw new Error();
          catalog = new Map(rows.map(item=>[item.code,item]));
        }
        if (signal.aborted || !panel.open) return;
        populate();
      } catch {
        if (signal.aborted || !panel.open) return;
        const retry = node('button','page-link','重试');
        retry.onclick = load;
        list.replaceChildren(node('span','','语种列表暂时不可用'),retry);
      }
    }
    function populate() {
      const choices = new Set(languages(config).filter(code=>catalog.has(code)));
      const frequent = ['en','zh','jp','de','fra','ru','kor','spa'];
      const all = [...catalog.values()].sort((a,b)=>label(a).localeCompare(label(b),document.documentElement.lang));
      const options = [...frequent.map(code=>catalog.get(code)).filter(Boolean), ...all.filter(row=>!frequent.includes(row.code))];
      const fields = new Map();
      list.replaceChildren();
      for (const row of options) {
        const option = node('label','translation-option');
        const check = node('input','');
        check.type = 'checkbox';
        check.value = row.code;
        check.setAttribute('aria-label',label(row));
        check.onchange = () => {
          if (check.checked) choices.add(row.code);
          else choices.delete(row.code);
          update();
        };
        option.translate = false;
        option.append(check,node('span','',label(row)),node('small','',row.code));
        list.append(option);
        fields.set(row.code,check);
      }
      const empty = node('p','translation-hint','没有匹配的语种');
      empty.hidden = true;
      list.append(empty);
      function update() {
        const count = node('span','translation-count',choices.size + ' / 4');
        count.setAttribute('role','status');
        selected.replaceChildren();
        for (const code of choices) {
          const chip = node('button','translation-chip',label(catalog.get(code)));
          chip.translate = false;
          chip.append(node('span','icon i-close'));
          chip.onclick = () => { choices.delete(code); update(); input.focus(); };
          selected.append(chip);
        }
        selected.append(count);
        for (const [code,check] of fields) {
          check.checked = choices.has(code);
          check.disabled = !check.checked && choices.size >= 4;
        }
        store.disabled = run.disabled = !choices.size;
      }
      input.oninput = () => {
        const term = input.value.trim().toLowerCase();
        let matches = 0;
        for (const {code,zh,en} of options) {
          const show = [code,zh,en].some(value=>value.toLowerCase().includes(term));
          fields.get(code).parentElement.hidden = !show;
          if (show) matches++;
        }
        empty.hidden = matches !== 0;
        list.scrollTop = 0;
      };
      reset.disabled = false;
      reset.onclick = () => {
        choices.clear();
        config.defaultLanguages.filter(code=>catalog.has(code)).forEach(code=>choices.add(code));
        input.value = '';
        input.oninput();
        update();
      };
      const confirm = search => {
        saved = {languages:[...choices]};
        save();
        panel.close();
        apply(search);
      };
      store.onclick = () => confirm(false);
      run.onclick = () => confirm(true);
      update();
      input.oninput();
    }
    load();
  }
  function localTerms(config) {
    if (saved.languages || !Array.isArray(config.localTerms)) return [];
    return config.localTerms.filter(term=>config.defaultLanguages.includes(/\p{Script=Han}/u.test(term)?'zh':'en'));
  }
  window.CatalogTranslation = {auto,languages,choose,localTerms};
})();
