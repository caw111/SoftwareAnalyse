// Nodes count distinct annotated papers. Each line represents a pair on the same paper.
(() => {
  const launch=document.querySelector('#open-topics');
  const mini=launch.querySelector('.topic-mini');
  const dialog=document.querySelector('#topic-dialog');
  const body=dialog.querySelector('.topic-body');
  const scopeLabel=dialog.querySelector('.network-scope');
  const names=new Map([...document.querySelectorAll('#topics a')].map(a=>[a.dataset.topic,window.uiSource?.(a)??a.textContent]));
  const number=n=>n.toLocaleString('en-US');
  let scope,graph,loading,selected,peer,graphRequest,paperRequest;
  let visible=false;
  launch.disabled=true;

  function el(tag,text,cls) {
    const item=document.createElement(tag);
    if (text!=null) item.textContent=text;
    if (cls) item.className=cls;
    return item;
  }
  function button(text,run,cls='secondary-button') {
    const item=el('button',text,cls);
    item.type='button';
    item.addEventListener('click',run);
    return item;
  }
  function route(text,params) {
    const link=el('a',text);
    link.dataset.route='';
    link.href='?'+new URLSearchParams(params);
    return link;
  }
  async function read(path,query,controller) {
    const timer=setTimeout(()=>controller.abort(),40000);
    try {
      const response=await fetch('/api/topic-network'+path+'?'+new URLSearchParams(query),
        {signal:controller.signal,credentials:'omit',headers:{Accept:'application/json'}});
      if (!response.ok) throw Object.assign(new Error(),{status:response.status});
      const data=await response.json();
      if (data.dataset!==query.dataset || data.revision!==query.revision) throw new Error();
      return data;
    } finally { clearTimeout(timer); }
  }
  function message(target,text,retry) {
    const note=el('p',text,'topic-message');
    note.setAttribute('role','status');
    target.replaceChildren(note);
    if (retry) target.append(button('重试',retry));
  }
  function failure(target,error,retry) {
    if (error.status===410) {
      message(target,'此目录版本已过期。');
      target.append(route('切换到最新目录',{dataset:scope.dataset}));
    } else message(target,'暂时无法读取主题数据。',retry);
  }
  function relatedTo(topic) {
    return graph.edges.filter(edge=>edge.topic===topic || edge.related===topic)
      .map(edge=>({topic:edge.topic===topic?edge.related:edge.topic,papers:edge.papers}));
  }
  // Use the same layout for the compact preview and the keyboard-accessible explorer.
  const slots=[[50,12],[83,26],[17,26],[83,56],[17,56],[69,85],[31,85]];
  function diagram(target,compact=false) {
    const center=graph.nodes.find(row=>row.topic===selected);
    const neighbors=relatedTo(selected);
    const lines=document.createElementNS('http://www.w3.org/2000/svg','svg');
    lines.setAttribute('aria-hidden','true');
    target.replaceChildren(lines);
    function point(row,x,y,isCenter) {
      const item=compact?el('span'):button(null,()=>choose(isCenter?'':row.topic),'topic-node');
      item.className='topic-node'+(isCenter?' central':'');
      item.style.left=x+'%';
      item.style.top=y+'%';
      item.dataset.mapTopic=row.topic;
      if (!compact) item.setAttribute('aria-pressed',String((isCenter&&!peer)||row.topic===peer));
      item.append(el('span',names.get(row.topic)),el('b',number(row.papers)));
      target.append(item);
    }
    point(center,50,47,true);
    const max=neighbors[0]?.papers || 1;
    neighbors.slice(0,compact?4:slots.length).forEach((other,index)=>{
      const [x,y]=compact?[[20,18],[80,18],[20,82],[80,82]][index]:slots[index];
      const line=document.createElementNS(lines.namespaceURI,'line');
      for(const [key,value] of Object.entries({x1:50,y1:47,x2:x,y2:y})) line.setAttribute(key,value+'%');
      line.setAttribute('stroke-width',1+Math.sqrt(other.papers/max)*(compact?2:5));
      lines.append(line);
      if (!compact) {
        line.dataset.peer=other.topic;
        const hit=line.cloneNode();
        hit.setAttribute('class','topic-hit');
        hit.setAttribute('stroke-width','18');
        hit.addEventListener('click',()=>choose(other.topic));
        lines.append(hit);
      }
      point(other,x,y,false);
    });
    if (!neighbors.length) target.append(el('small','此主题暂无共同标注的论文。'));
  }
  async function loadGraph() {
    if (!scope || loading || graph) return;
    const controller=graphRequest=new AbortController();
    loading=true;
    message(mini,'正在读取主题网络…');
    if (dialog.open) message(body,'正在读取主题网络…');
    try {
      const data=await read('',scope,controller);
      if (controller!==graphRequest) return;
      const nodes=data.nodes.filter(row=>names.has(row.topic)&&row.papers>0);
      graph={nodes,edges:data.edges.filter(row=>names.has(row.topic)&&names.has(row.related))};
      if (!nodes.some(row=>row.topic===selected)) selected=nodes[0]?.topic;
      if (nodes.length) diagram(mini,true);
      else message(mini,'此目录暂无已标注的论文。');
      if (dialog.open) explore();
    } catch(error) {
      if (controller!==graphRequest) return;
      message(mini,'主题网络加载失败，点击重试。');
      if (dialog.open) failure(body,error,loadGraph);
    } finally { if (controller===graphRequest) loading=false; }
  }
  function explore() {
    if (!graph) {
      if (loading) message(body,'正在读取主题网络…');
      else loadGraph();
      return;
    }
    if (!graph.nodes.length) {
      message(body,'此目录暂无已标注的论文。');
      if (scope.dataset==='demo') body.append(route('查看真实数据',{dataset:'real'}));
      return;
    }
    const left=el('section',null,'topic-plot');
    const label=el('label','中心主题');
    const select=el('select');
    for (const row of graph.nodes) select.add(new Option(names.get(row.topic),row.topic));
    select.value=selected;
    select.onchange=()=>focusTopic(select.value);
    label.append(select);
    const plot=el('div',null,'topic-chart');
    diagram(plot);
    const hint=el('p','中心数字为该主题的论文数，外围数字为同时标注两个主题的论文数。选择连线或外围主题查看共同论文。');
    const search=route('按此主题检索题名',{dataset:scope.dataset,revision:scope.revision,topic:selected,type:'PAPER',sort:'year'});
    left.append(label,plot,hint,search);
    body.replaceChildren(left,el('section',null,'topic-evidence'));
    choose(peer);
  }
  function focusTopic(topic) {
    selected=topic;
    peer='';
    diagram(mini,true);
    explore();
    body.querySelector('select').focus({preventScroll:true});
  }
  function choose(topic) {
    peer=topic;
    for (const point of body.querySelectorAll('.topic-node')) {
      point.setAttribute('aria-pressed',String(point.dataset.mapTopic===(peer||selected)));
    }
    for (const line of body.querySelectorAll('line[data-peer]')) {
      line.classList.toggle('selected',line.dataset.peer===peer);
    }
    const evidence=body.querySelector('.topic-evidence');
    const head=el('div',null,'topic-evidence-head');
    const title=el('h3');
    const current=peer?relatedTo(selected).find(row=>row.topic===peer):graph.nodes.find(row=>row.topic===selected);
    title.append(el('span',names.get(selected)));
    if (peer) title.append(' × ',el('span',names.get(peer)));
    title.append(el('b',number(current.papers)));
    head.append(title);
    if (peer) head.append(button('设为中心主题',()=>focusTopic(peer)),button('仅看中心主题',()=>choose('')));
    const papers=el('div',null,'topic-papers');
    evidence.replaceChildren(head,papers);
    const cursors=[''];
    async function load(page) {
      paperRequest?.abort();
      const controller=paperRequest=new AbortController();
      message(papers,'正在读取论文…');
      const params={...scope,topic:selected,related:peer,after:cursors[page]};
      try {
        const data=await read('/papers',params,controller);
        if (controller!==paperRequest || !dialog.open) return;
        if (!data.items.length) {message(papers,'暂无匹配论文。');return;}
        const list=el('ol');
        for (const paper of data.items) {
          const item=el('li');
          const title=route(paper.title,{...scope,work:paper.id});
          const meta=el('small',[paper.year,paper.venue].filter(Boolean).join(' · '));
          title.translate=meta.translate=false;
          item.append(title,meta);
          list.append(item);
        }
        papers.replaceChildren(list);
        if (page || data.hasMore) {
          const prev=button('上一页',()=>load(page-1));
          const next=button('下一页',()=>load(page+1));
          prev.disabled=page===0;
          next.disabled=!data.hasMore;
          cursors[page+1]=data.items.at(-1).id;
          const nav=el('div',null,'topic-paging');
          nav.append(prev,el('span',number(page+1)),next);
          papers.append(nav);
        }
        evidence.scrollTop=0;
        if (matchMedia('(max-width:760px)').matches && dialog.scrollTop>evidence.offsetTop-100) {
          dialog.scrollTop=Math.max(0,evidence.offsetTop-dialog.querySelector('header').offsetHeight);
        }
      } catch(error) {
        if (controller===paperRequest && dialog.open) failure(papers,error,()=>load(page));
      }
    }
    load(0);
  }

  function close() {
    if (dialog.open) dialog.close();
    launch.setAttribute('aria-expanded','false');
    paperRequest?.abort();
    paperRequest=null;
  }
  dialog.addEventListener('cancel',event=>{event.preventDefault();close();});
  dialog.querySelector('#close-topics').onclick=close;
  launch.onclick=()=>{
    scopeLabel.replaceChildren(el('span',scope.dataset==='demo'?'演示数据':'真实数据'),' · R'+scope.revision+' · ',
      el('span','全库已标注论文，排除已撤回和已删除记录'));
    launch.setAttribute('aria-expanded','true');
    dialog.showModal();
    explore();
  };
  const observer=new IntersectionObserver(entries=>{
    visible=entries.at(-1).isIntersecting;
    if (visible) loadGraph();
  });
  observer.observe(launch);
  window.TopicNetwork={
    pause() {
      close();
      launch.disabled=true;
    },
    setScope(dataset,revision,topic) {
      launch.disabled=false;
      if (scope?.dataset!==dataset || scope?.revision!==revision) {
        graphRequest?.abort();
        graphRequest=graph=null;
        loading=false;
        scope={dataset,revision};
        mini.replaceChildren();
      }
      selected=topic || graph?.nodes[0]?.topic;
      peer='';
      if (graph?.nodes.length) {
        if (!graph.nodes.some(row=>row.topic===selected)) selected=graph.nodes[0].topic;
        diagram(mini,true);
      } else if (visible) loadGraph();
    }
  };
})();
