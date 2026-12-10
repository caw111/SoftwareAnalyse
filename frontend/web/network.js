import {node, button, field, form, controls, facts, paging, link, disclosure, params} from './ui.js';

const graphKeys = ['q','topic','scholar','institution','field','venue','publisher','oa','from','to','excludeRetracted','includeDescendants','institutionScope','booleanQuery','openFulltext','ccfTier','variant'];
const pair = edge => [edge.source, edge.target].sort().join('\n');

function drawGraph(container, graph, select) {
  const canvas = node('canvas', null, 'migration-network');
  canvas.tabIndex = 0;
  canvas.setAttribute('aria-label', '共著网络图。方向键平移，Home 重置。图下方提供学者与证据列表。');
  const context = canvas.getContext('2d');
  const points = new Map(graph.nodes.map((person, index) => {
    const angle = index * Math.PI * (3 - Math.sqrt(5));
    const radius = Math.sqrt(index / Math.max(1, graph.nodes.length - 1)) * .44;
    return [person.id, {...person,x:Math.cos(angle) * radius,y:Math.sin(angle) * radius}];
  }));
  let scale = 1, x = 0, y = 0, selected = new Set(), pressed;
  function position(point) {
    const unit = Math.min(canvas.clientWidth,canvas.clientHeight) * scale;
    return [canvas.clientWidth/2 + x + point.x*unit, canvas.clientHeight/2 + y + point.y*unit];
  }
  function paint() {
    if (!canvas.isConnected || !context) return;
    const ratio = window.devicePixelRatio || 1;
    canvas.width = canvas.clientWidth*ratio;
    canvas.height = canvas.clientHeight*ratio;
    context.scale(ratio,ratio);
    for (const edge of graph.edges) {
      const start = points.get(edge.source), end = points.get(edge.target);
      if (!start || !end) continue;
      const highlighted = selected.has(pair(edge));
      context.beginPath();
      context.moveTo(...position(start)); context.lineTo(...position(end));
      context.strokeStyle = highlighted ? '#ab4a23' : '#9eb9ab';
      context.lineWidth = highlighted ? 3 : 1;
      context.stroke();
    }
    for (const point of points.values()) {
      const [left,top] = position(point);
      context.beginPath();
      context.arc(left,top,graph.nodes.length > 120 ? 3 : 5,0,Math.PI*2);
      context.fillStyle = '#286652';
      context.fill();
      if (graph.nodes.length < 36 || scale >= 2) {
        context.font = '12px sans-serif'; context.fillStyle = '#183f34';
        context.fillText(point.name,left + 7,top - 6,120);
      }
    }
  }
  function zoom(factor) {
    scale = Math.max(.25, Math.min(8,scale*factor));
    paint();
  }
  function reset() { x = y = 0; scale = 1; paint(); }
  canvas.addEventListener('wheel', event => { event.preventDefault(); zoom(event.deltaY < 0 ? 1.15 : .87); }, {passive:false});
  canvas.addEventListener('pointerdown', event => {
    canvas.setPointerCapture(event.pointerId);
    pressed = {startX:event.clientX,startY:event.clientY,x,y};
  });
  canvas.addEventListener('pointermove', event => {
    if (!pressed) return;
    x = pressed.x + event.clientX - pressed.startX;
    y = pressed.y + event.clientY - pressed.startY;
    paint();
  });
  canvas.addEventListener('pointercancel', () => { pressed = null; });
  canvas.addEventListener('pointerup', event => {
    if (pressed && Math.hypot(event.clientX-pressed.startX,event.clientY-pressed.startY) < 5) {
      const viewport = canvas.getBoundingClientRect();
      const hit = [...points.values()].find(point => {
        const [left,top] = position(point);
        return Math.hypot(left+viewport.left-event.clientX,top+viewport.top-event.clientY) <= 10;
      });
      if (hit) select(hit);
    }
    pressed = null;
  });
  canvas.addEventListener('keydown', event => {
    const offsets = {ArrowLeft:[-20,0],ArrowRight:[20,0],ArrowUp:[0,-20],ArrowDown:[0,20]};
    if (event.key === 'Home') { event.preventDefault(); reset(); }
    const offset = offsets[event.key];
    if (offset) { event.preventDefault(); x += offset[0]; y += offset[1]; paint(); }
  });
  const observer = new ResizeObserver(paint);
  observer.observe(canvas);
  container.append(controls(button('放大', () => zoom(1.25)),button('缩小', () => zoom(.8)),button('适应窗口', reset)),canvas);
  paint();
  return {
    highlight(edges) { selected = new Set(edges.map(pair)); paint(); },
    close() { observer.disconnect(); }
  };
}

export function mountNetwork(host, {state, api, status, signal, detailUrl}) {
  const output = node('section', null, 'migration-stack');
  const revision = node('p');
  const boundaries = new URLSearchParams(location.search);
  const inherited = Object.fromEntries(graphKeys.filter(key => boundaries.has(key)).map(key => [key,boundaries.getAll(key)]));
  const fields = [
    field('关键词', 'q', {value:state.q}),
    field('历史署名机构编号（每行一项）','institution',{value:inherited.institution?.join('\n'),type:'textarea'}),
    field('研究领域（每行一项）','field',{value:inherited.field?.join('\n'),type:'textarea'}),
    field('起始年份','from',{value:state.from,type:'number'}),
    field('终止年份','to',{value:state.to,type:'number'}),
    field('数据目录','dataset',{value:state.dataset,options:{real:'真实数据',demo:'演示数据'}})
  ];
  let chart;
  async function load(values, latest = false) {
    const input = Object.fromEntries(values);
    for (const key of ['institution','field']) input[key] = input[key].split(/\r?\n/).map(value => value.trim()).filter(Boolean);
    const scope = {...inherited,...input,type:'PAPER',revision:latest ? null : state.revision};
    status.textContent = '正在计算共著网络…';
    try {
      const graph = await api('/api/graph?' + params(scope));
      if (signal.aborted) return;
      status.textContent = '';
      revision.textContent = '目录版本 ' + graph.revision + ' · ' + graph.notes;
      chart?.close();
      output.replaceChildren();
      chart = renderNetwork(output, {api, status, graph, scope:{...scope,revision:graph.revision}, detailUrl, signal});
    } catch (error) {
      if (signal.aborted) return;
      status.textContent = error.message + (chart ? ' 下方仍显示前一次成功加载的网络。' : '');
    }
  }
  const search = form(fields,'加载共著网络',values => load(values),status);
  signal.addEventListener('abort', () => chart?.close(), {once:true});
  host.append(search,button('按最新目录加载',() => load(new FormData(search),true)),revision,output);
  if (graphKeys.some(key => state[key])) load(new FormData(search));
}

function renderNetwork(output, {api, status, graph, scope, detailUrl, signal}) {
  const names = new Map(graph.nodes.map(person => [person.id,person.name]));
  const chosen = node('div');
  const graphHost = node('div');
  const pathResult = node('div');
  const evidence = node('div');
  const start = field('起点学者编号','start',{required:true,maxLength:80});
  const end = field('终点学者编号','end',{required:true,maxLength:80});
  let currentEvidence = 0;
  const endpoint = (suffix, fields) => '/api/graph/' + suffix + '?' + params({...scope,...fields});

  function select(person) {
    chosen.replaceChildren(node('p',person.name + ' · ' + person.id),controls(
      button('设为起点', () => { start.lastElementChild.value = person.id; }),
      button('设为终点', () => { end.lastElementChild.value = person.id; }),
      link('学者门户','directory.html?' + params({view:'scholar',id:person.id,dataset:scope.dataset,revision:scope.revision}))
    ));
  }

  async function readEvidence(edge,page = 0) {
    const sequence = ++currentEvidence;
    try {
      const data = await api(endpoint('evidence',{source:edge.source,target:edge.target,page,size:20}));
      if (signal.aborted || sequence !== currentEvidence) return;
      status.textContent = '';
      const rows = node('ul');
      for (const item of data.items) {
        const row = node('li');
        row.append(link(item.title, detailUrl(item, scope)));
        rows.append(row);
      }
      evidence.replaceChildren(node('h3', '共同论文 · ' + data.total + ' 篇'), rows, paging(data,next => readEvidence(edge,next)));
      evidence.scrollIntoView({block:'nearest'});
    } catch (error) { if (!signal.aborted && sequence === currentEvidence) status.textContent = error.message; }
  }
  const evidenceButton = edge => button((names.get(edge.source) || edge.source) + ' — ' + (names.get(edge.target) || edge.target) + ' · ' + edge.weight + ' 篇', () => readEvidence(edge));
  const pathForm = form([start,end],'计算最短共著路径',async values => {
    const result = await api(endpoint('path',Object.fromEntries(values)));
    if (signal.aborted) return;
    chart.highlight(result.edges);
    pathResult.replaceChildren(node('p',result.message));
    if (result.found) pathResult.append(node('p',result.nodes.map(person => person.name).join(' → ') + ' · ' + result.hops + ' 跳'),controls(...result.edges.map(evidenceButton)));
  },status);
  const scholars = node('div');
  async function searchScholars(q,page = 0) {
    const results = await api('/api/scholars?' + params({q,page,size:20,dataset:scope.dataset,revision:scope.revision}));
    if (signal.aborted) return;
    scholars.replaceChildren(controls(...results.items.map(person => button(person.name + ' · ' + person.id,() => select(person)))),
      paging(results,next => searchScholars(q,next).catch(error => { status.textContent = error.message; })));
  }
  const finder = form([field('学者姓名、确认别名或编号','q',{maxLength:80})],
    '查找同目录学者',values => searchScholars(values.get('q')),status);

  function listPages(rows, render) {
    const host = node('div',null,'migration-stack');
    const size = 20;
    function pageAt(page) {
      const links = rows.slice(page*size,(page+1)*size).map(render);
      host.replaceChildren(controls(...links),paging({page,size,total:rows.length},pageAt));
    }
    pageAt(0);
    return host;
  }
  output.append(facts([
    ['统计论文',graph.metrics.totalPapers],['学者节点',graph.metrics.nodes],['合作关系',graph.metrics.edges],
    ['孤立节点',graph.metrics.isolatedNodes],['未识别署名',graph.metrics.unidentifiedContributions]
  ]),graphHost,chosen,
  disclosure('查找图中学者',listPages(graph.nodes,person => button(person.name + ' · ' + person.id,() => select(person)))),
  disclosure('查看合作边证据',listPages(graph.edges,evidenceButton)),
  node('h2','最短共著路径'),finder,scholars,pathForm,pathResult,evidence);
  const chart = drawGraph(graphHost,graph,select);
  return chart;
}
