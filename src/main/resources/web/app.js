'use strict';

let windowId;
function initWindow() {
  // A duplicated tab may inherit sessionStorage. Only the current holder may resume.
  const fresh = () => Array.from(crypto.getRandomValues(new Uint8Array(32)), b => b.toString(16).padStart(2,'0')).join('');
  const prior = sessionStorage.getItem('rehearsal');
  return new Promise((resolve, reject) => {
    const hold = key => navigator.locks.request('receipt-' + key, {ifAvailable:true}, lock => {
      if (!lock) return hold(fresh());
      windowId = key;
      sessionStorage.setItem('rehearsal', key);
      resolve();
      return new Promise(() => {});
    }).catch(reject);
    if (navigator.locks) hold(prior || fresh());
    else { windowId = fresh(); resolve(); }
  });
}
const draftKey = () => JSON.stringify([windowId,state.conditions.id,state.conditions.film,state.revision]);

let browsing = true;
function setMode(show) {
  browsing = show;
  document.body.classList.toggle('scout-mode',show);
  updateHeading();
  el('back').hidden = show || state?.phase !== 'SETUP';
}

// Keep the question and the sticky stage label in sync, including on reload
// and when a background report finishes during a rehearsal.
function updateHeading() {
  const c = state?.conditions;
  const phase = state?.phase;
  const ask = (step, question, guide) => {
    el('nav-mode').textContent=step;
    el('question').textContent=question;
    el('guide').textContent=guide;
  };
  if (!browsing) {
    const cue=c.cue;
    if (state.invites && phase!=='REVEALED') return ask('Live rehearsal', phase==='LOCKED'?'Ready to reveal both answers?':'Who has locked in?',
      'Send each player their own link. Share the room code separately. Only you can reveal the answers.');
    if (phase==='SETUP') return ask('Coach’s call','What should each player do?',
      `In this drill, ${cue} appears at +1s — one second after the round starts (prep ends). Choose who moves and who waits.`);
    if (phase==='REVEALED' && scoreLine(state.previous,state.grades||[])[2]===false)
      return ask('Target comparison','What if the coach changed the targets?',
        'Compare each +1s decision with its new target. The two scores measure different instructions.');
    if (phase==='REVEALED') return ask(state.previous?'Revised call · Results':'Team results',
      state.previous?'Did the new call change their timing?':state.grades?.length?'Who moved at the right time?':'Where did the players disagree?',
      `Only the move or hold decision at +1s is scored — one second after the round starts (prep ends).`);
    if (phase==='LOCKED') return ask('Reveal answers','Ready to compare both answers?',
      'Bring both players back to see how their choices match the coach’s timing targets.');
    const role=roleName(phase.slice(-1));
    if (phase.startsWith('HANDOFF')) return ask('Pass the screen',`Is ${role} ready to answer?`,
      'Give the screen to one player at a time so each can answer privately.');
    return ask(role+' · Private answer',`${role}, what did the coach mean?`,
      `Tap your spot, then choose a signal and your action at +1s — one second after the round starts (prep ends).`);
  }
  if (!report) return ask('Match prep','Ready to test a team call?',
    'While we read the matches, give two players one instruction and check when each would move.');
  const map=el('map').value, spot=!el('spots').hidden, op=!el('operators').hidden;
  const context=`${report.team.name} · ${map?title(map):'All maps'} · ${el('side').value?sideName(el('side').value):'Both sides'}`;
  if (spot && el('pair-panel') && !el('pair-panel').hidden) return ask('Round selection','Which two rounds should we review?',
    `${context} — compare the usual spot with the exception. Use your footage to check the sightline.`);
  if (el(op?'operators':spot?'spots':'ranks').querySelector('.stress[open], .op-check[open]'))
    return ask('Series check','What if we leave out one series?',
      `${context} — remove one entire match series at a time and check ${op?'the same position':spot?'the same '+title(el('ability').value)+' spot':'the same two maps'} again.`);
  if (op) return ask('Operator review','Where did the sniper start and land hits?',
    'Counts per 5 m square　·　Orange = most frequent spots　·　Mint = other spots　·　White outline = selected spot');
  if (spot) return ask('Sentinel positions','Where did the player stand?',
    'Numbers show uses per 5 m square in the first second, before the first enemy kill. Shading shows where players stood across matches.');
  ask('Opponent scouting','Which map should we practice first?',
    'Compare how often the opponent used an ability in the first second of a round, before the first enemy kill.');
}
document.addEventListener('toggle', e=>{
  if (e.target.matches('.stress, .op-check')) {
    updateHeading();
    if (e.target.open && !e.target.closest('[hidden]')) window.scrollTo(0,0);
  }
},true);

function practiceChoice(c) {
  const saved = sessionStorage.getItem(draftKey()+'-spot') || c.brief.practiceSpot || 'Repeat';
  const option = name => {
    const key=name.toLowerCase(), counts=c.brief.counts;
    return `<label class="${key}"><input type="radio" name="practiceSpot" value="${name}" ${saved===name?'checked':''}>
      <span>${name}${counts?' · '+counts[key]+'/'+counts.uses:''}<small>Round ${esc(c.film[key].round)}</small></span></label>`;
  };
  return `<fieldset class="practice-choice"><legend>Round this call assumes</legend>
    <div>${option('Repeat')}${option('Exception')}</div></fieldset>`;
}

function coachForm(retry) {
  const value = sessionStorage.getItem(draftKey()) ?? (retry ? '' : state.call);
  const target = role => `<label>${role}<select name="${role.toLowerCase()}">
    <option value="">No target</option><option>Go now</option><option>Hold</option></select></label>`;
  return `<form id="coach-form" data-retry="${retry}">
    <div class="coach-fields"><div class="coach-copy">
    ${!retry && state.conditions.brief ? practiceChoice(state.conditions) : ''}
    <label for="coach-call">${retry ? 'Try another call' : 'Your call to both players'}</label>
    <textarea id="coach-call" maxlength="400" required placeholder="${escapeHtml(state.conditions.exampleCall)}">${escapeHtml(value)}</textarea>
    <div class="routes"><span>Coach’s route</span><button type="button" data-route="Left">+ Left</button><button type="button" data-route="Right">+ Right</button></div>
    </div>${pinPicker('Coach',JSON.parse(sessionStorage.getItem(draftKey()+'-pin')))}</div>
    <fieldset class="targets"><legend>When ${esc(state.conditions.cue)} appears (+1s)</legend>
      <div>${target('Entry')}${target('Cover')}</div>
      <p>Targets stay hidden until reveal. Choose No target to skip scoring that player.</p>
    </fieldset>
    <div class="launch">
      ${!retry && state.canInvite ? '<button type="submit" id="invite" value="invite">Lock & invite players ↗</button>' : ''}
      <button type="submit" class="primary">${!retry && state.canInvite ? 'Pass one screen' : retry ? 'Try revised call' : 'Lock & start rehearsal'} ↗</button></div>
  </form>`;
}

const rival = id => report?.rivals?.[id] || '';
function render() {
  setMode(browsing && state.phase === 'SETUP');
  document.body.classList.toggle('revealed',state.phase==='REVEALED');
  const c=state.conditions, real=c.id.includes('/');
  el('practice').textContent=real?'Resume selected rehearsal →':'Open standalone practice →';
  document.body.classList.toggle('paired',!!c.brief);
  el('source').textContent=real?'GRID · observed':'Standalone practice';
  el('scene-title').textContent=c.cue+' at round start';
  el('scene-situation').textContent=sceneDescription(c);
  el('observation').textContent=real?'Visibility to your team is unknown.':'No match data used.';
  el('scene-events').innerHTML=c.events.map((e,i)=>`<li><b>${i===0?'Start':i===1?'+1s':'+4s'}</b> ${esc(i===1?c.cue+' appears':i===2?confirmation(c).replace('+4s · ',''):e.slice(6))}</li>`).join('');
  if (state.invites && state.phase !== 'REVEALED') {
    stage.innerHTML = roomPanel();
  } else if (state.phase === 'SETUP') {
    stage.innerHTML = `<div class="stage-heading"><h2>Coach’s instructions</h2>
      <p>Entry goes in first. Cover protects Entry. ${state.canInvite?'Invite both or pass one screen.':'They’ll take turns on this screen.'}</p></div>${coachForm(false)}`;
  } else if (state.phase.startsWith('HANDOFF')) {
    const role = state.phase.endsWith('A') ? 'A' : 'B';
    stage.innerHTML = `${callCard()}<div class="handoff">
      <div class="handoff-letter">${role}</div><h2>Pass the screen to ${roleName(role).toLowerCase()}.</h2>
      <p>${role === 'B' ? 'Entry has locked their answer. Cover answers independently.' : 'Read the call and choose what you understood.'}</p>
      <button class="primary" data-action="enter" data-role="${role}">Continue as ${role} · ${roleName(role)} <span>→</span></button>
    </div>${sealed(role === 'A' ? 'B' : 'A')}`;
  } else if (state.phase.startsWith('ANSWER')) {
    stage.innerHTML = answerForm(state.role);
  } else if (state.phase === 'LOCKED') {
    stage.innerHTML = `${callCard()}<div class="ready"><h2>Both answers are locked.</h2>
      <p>Bring both players back to compare their answers.</p></div>
      <div class="sealed-pair">${sealed('A')}${sealed('B')}</div>
      <button class="primary reveal-button" data-action="reveal">Reveal both answers <span>↗</span></button>`;
  } else if (state.phase === 'REVEALED') {
    stage.innerHTML = receipt();
  }
  const choice=stage.querySelector('[name=practiceSpot]:checked');
  el('film').innerHTML=choice ? roundCard(c,choice.value) : filmText(c);
  stage.setAttribute('aria-busy', 'false');
  restoreMapFocus();
  scheduleCoachPoll();
}

async function refresh() {
  const response = await fetch('/api/state', {cache: 'no-store', headers:{'X-Rehearsal':windowId}});
  if (!response.ok) throw new Error('Could not connect to the rehearsal. Refresh to try again.');
  state = await response.json();
  el('practice').disabled=false;
  render();
}

// Only the active player's map stays interactive while a shared-screen draft saves.
// Coalesce taps and merge the latest pin into the acknowledged answer.
let queuedPin;
function saveSharedPin(pin) {
  // Relative arrow presses during this save start at the latest local tap.
  stage.querySelector('.pin-picker').dataset.pinValue=JSON.stringify(pin);
  if(busy) { queuedPin=pin; return; }
  act('draft',{role:state.role,answer:{...state.ownAnswer,pin,route:null}});
}

function acceptSave(action,result) {
  sessionStorage.removeItem(draftKey());
  sessionStorage.removeItem(draftKey()+'-pin');
  sessionStorage.removeItem(draftKey()+'-spot');
  state = result;
  if (action === 'select' || action === 'new') {
    browsing = action === 'new';
    if (browsing && !report) showScouting();
  }
  if (action !== 'draft') window.scrollTo(0,0);
  notice('');
  render();
}

// A lost response may hide a committed write. Read it back, never replay it.
let recovering;
let rejection = '';
async function act(action, extras = {}) {
  if (busy || recovering) return;
  rejection = '';
  const deadline=pollDeadline(45000);
  busy = true;
  stage.querySelectorAll('button').forEach(button => {
    button.disabled = action!=='draft' || !button.matches('.pin-map,[data-clear-pin]');
  });
  try {
    const response = await fetch(`/api/${action}`, {
      method: 'POST', signal:deadline.signal,
      headers: {'Content-Type': 'application/json', 'X-Call-Receipt': '1', 'X-Rehearsal':windowId},
      body: JSON.stringify({attempt: state.attempt, revision: state.revision, ...extras})
    });
    const result = await response.json();
    if (!response.ok) throw new Error(result.error || 'Could not save. Try again.');
    acceptSave(action,result);
  } catch (error) {
    queuedPin=undefined;
    recovering={action,error:error.name==='Error' ? error.message : null};
    notice(recovering.error || 'Connection lost. Reconnecting to your room…');
  } finally {
    deadline.clear();
    busy = false;
    stage.querySelectorAll('button').forEach(button => button.disabled = !!recovering);
    scheduleCoachPoll();
    const pin=queuedPin;
    queuedPin=undefined;
    if(pin!==undefined && action==='draft' && state.role===extras.role) saveSharedPin(pin);
  }
}

stage.addEventListener('click', event => {
  const button = event.target.closest('button');
  if (!button || busy) return;
  if (button.id==='replay') return replay(button);
  if (button.dataset.copy) return copyInvite(button);
  if (button.dataset.route) {
    const field = el('coach-call');
    const value = field.value.replace(/^(Left|Right) passage\.\s*/, '');
    field.value = button.dataset.route + ' passage. ' + value;
    field.dispatchEvent(new Event('input',{bubbles:true}));
    return;
  }
  if (button.dataset.key) {
    act('draft', {role: state.role, answer: {...state.ownAnswer, [button.dataset.key]: button.dataset.value || null}});
    return;
  }
  if (button.dataset.action) {
    act(button.dataset.action, {
      role: button.dataset.role || state.role,
      ...(button.dataset.action === 'lock' ? {answer: state.ownAnswer || {}} : {})
    });
  }
});
stage.addEventListener('input', event => {
  if (event.target.name === 'practiceSpot') {
    sessionStorage.setItem(draftKey()+'-spot', event.target.value);
    el('film').innerHTML=roundCard(state.conditions,event.target.value);
  }
  if (event.target.id === 'coach-call') {
    sessionStorage.setItem(draftKey(), event.target.value);
  }
});
stage.addEventListener('submit', event => {
  event.preventDefault();
  const retry = event.target.dataset.retry === 'true';
  const call = document.querySelector('#coach-call').value;
  if (!call.trim()) {
    notice('Enter a call first.');
    return;
  }
  const f = new FormData(event.target);
  act(retry ? 'retry' : event.submitter?.value==='invite' ? 'invite' : 'start', {call,practiceSpot:f.get('practiceSpot'),intent:{pin:JSON.parse(event.target.querySelector('.pin-picker').dataset.pinValue),entry:f.get('entry')||null,cover:f.get('cover')||null}});
});

initWindow().then(refresh).then(() => { if (browsing) showScouting(); }).catch(error => { notice(error.message); stage.setAttribute('aria-busy', 'false'); });

let report;
let requestId = 0;
function options(values, label) {
  return `<option value="">${label}</option>` + [...new Set(values)].sort().map(value =>
    `<option value="${esc(value)}">${esc(title(value))}</option>`).join('');
}

let scope = 'all';
let locations, rankFilters, spotScope='latest';
function stability(drops,left,right,uses) {
  const map = !!right, n=drops.length;
  if (!n) return '';
  const count=k=>drops.filter(d=>d.outcome===k).length;
  const verdict=map?(count('kept')===n?'Review '+title(left)+' first':'Prepare both maps'):
    (count('kept')===n?'All checks passed':'Check the exceptions');
  const fraction=(h,r)=>r?h+'/'+r:'No sample';
  const rateText=(h,r)=>r?fraction(h,r)+' · '+(100*h/r).toFixed(1)+'%':'No sample';
  const labels={kept:map?'Still ahead':'Same spot',held:'Too little evidence',tie:'Tie',reversed:'Lead flips'};
  return `<details class="stress"><summary>Check one series at a time <span>${map?'Compare both maps':count('kept')+'/'+n+' checks keep the same spot'}</span></summary>
    <div class="decision"><strong>${esc(verdict)}</strong> ${map?'Sole lead':'Same spot'} ${count('kept')}/${n} · Tied ${count('tie')}/${n} · Too little evidence ${count('held')}/${n}${count('reversed')?' · Flipped '+count('reversed')+'/'+n:''}</div>
    <p>${map?'Each row leaves out one series, starting with the most uses.':
      `${drops[0].hits?'Without the busiest series, <b>'+fraction(drops[0].count,drops[0].hits)+' uses</b> were in the original spot.':'No uses remain without the busiest series.'} Each row starts with all series.`}</p>
    <div class="scroll"><table><thead><tr><th>Series left out</th><th>${map?esc(title(left))+" · uses / rounds left":'Spot uses / uses left'}</th><th>${map?esc(title(right))+' · uses / rounds left':'Series at this spot / remaining series'}</th><th>Result</th></tr></thead>
    <tbody>${drops.map(d=>`<tr><td>${esc(rival(d.series))} · #${esc(d.series)}${!map && uses===d.hits?' · No uses':''}</td><td>${map?rateText(d.left.hits,d.left.rounds):rateText(d.count,d.hits)}</td>
      <td>${map?rateText(d.right.hits,d.right.rounds):fraction(d.repeats,n-1)}</td><td>${labels[d.outcome]}</td></tr>`).join('')}</tbody></table></div>
    <p>${map?'Each map needs 12+ rounds and 3+ hits across 2+ series. Only this pair is compared.':'The same spot needs more than half of all uses, at least 3 uses and at least 2 series. These are past results.'}</p></details>`;
}
const qualifies = v => v.rounds>=12 && v.hits>=3 && v.repeats>=2;
const current = r => scope==='latest' ? r.latest : r;
const selection = r => [report.team.id,r.map,r.side,r.ability].join('/')+(scope==='latest'?'/latest':'');
function samples(r) {
  const list = r.samples.filter(m=>scope==='all'||m.teamName===report.team.name);
  const sum = key=>list.reduce((n,m)=>n+m[key],0);
  if (!list.length) return '<span>No series</span>';
  return `<details><summary>${list.length} map records</summary>
    <div class="ledger"><b>${scope==='all'?'All team names':'Latest team name'} · ${sum('hits') ? `first kill for team ${sum('first')}/${sum('hits')} · ties ${sum('tied')}/${sum('hits')}` : 'no hits'}</b>
      ${list.slice().sort((a,b)=>a.hits-b.hits).map(m=>`<div class="${m.hits?'':'zero'}">#${esc(m.series)} · Map ${m.number} · ${esc(m.teamName)} &nbsp; <b>${m.hits}/${m.rounds}</b></div>`).join('')}</div></details>`;
}
function frequency(v,selected) {
  if (!v.rounds) return '<div class="no-data">No eligible rounds</div>';
  return `<div class="freq ${selected?'active':''}"><div><strong>${v.hits}/${v.rounds}</strong><b>${(100*v.hits/v.rounds).toFixed(1)}%</b>
    <span>${v.repeats}/${v.series} series</span></div>
    <progress max="${v.rounds}" value="${v.hits}" aria-label="Fraction of rounds"></progress></div>`;
}
function drawReport() {
  if (!report) return;
  const side = el('side').value, ability = el('ability').value, map = el('map').value;
  const rows = report.rows.filter(r=>(!map||r.map===map) && (!side||r.side===side)
    && (ability?r.cue===ability:r.hits>0));
  const focus = side && ability && !map;
  const leader = focus && report.leaders.find(l=>l.side===side && l.ability===rows[0]?.ability);
  const flipped = leader && leader.all!==leader.latest;
  const common = r=> !!r.call && qualifies(r.latest);
  const label = scope==='all'?'All team names':'Latest team name';
  const other = scope==='all'?'latest':'all';
  const message = map && rows.length===1 && !rows[0].latest.rounds ? 'No rounds under the latest name' :
    map && rows.length===1 && !common(rows[0]) ? 'Comparison held · one scope falls short' : leader ? (flipped ? `${title(leader[scope])} first. ${title(leader[other])} leads under ${other==='all'?'all names':'the latest name'}.`
    : `${title(leader.all)} leads under both name filters.`)
    : focus ? 'Comparison held · too few common maps or a tie' : 'Compare opening abilities';
  el('verdict').textContent = message;
  el('eyebrow').textContent = (flipped?'Map leader changes  /  ':'') + label + '  ·  ' + (side?sideName(side):'Both sides')+'  /  '+(ability||'All abilities');
  el('basis').textContent = `One team ID, even after a name change. Include earlier team names or count only ${report.team.name}. Series show how many had a use.`;
  document.querySelectorAll('[data-scope]').forEach(b=>b.setAttribute('aria-pressed',b.dataset.scope===scope));
  rows.sort((a,b)=> Number(common(b)&&focus)-Number(common(a)&&focus) ||
    Number(qualifies(current(b)))-Number(qualifies(current(a))) ||
    current(b).hits/(current(b).rounds||1)-current(a).hits/(current(a).rounds||1) || current(b).hits-current(a).hits);
  const pair = focus && report.comparisons.find(v=>v.side===side && v.ability===rows[0]?.ability && v.latest===(scope==='latest'));
  el('map-check').innerHTML=pair?stability(pair.drops,pair.left,pair.right):'';
  updateHeading();
  let close=false;
  if (pair) {
    const [x,y]=[pair.left,pair.right].map(m=>current(rows.find(r=>r.map===m)));
    const gap=100*(x.hits/x.rounds-y.hits/y.rounds);
    close=gap<5;
    if (close) el('verdict').textContent=`${title(pair.left)} and ${title(pair.right)} · only ${gap.toFixed(1)} percentage points apart`;
  }
  const header = `<div class="line legend"><span>Map · ${label}</span><span>All team names · uses / rounds</span>
    <span>Latest team name · uses / rounds</span><span>Practice</span></div>`;
  const entries=rows.map(r=>{
    const top = leader && r.map===leader[scope];
    return `<article class="line ${top?'leader'+(close?' near':''):''}">
      <div><b>${esc(title(r.map))} ${top&&!close?'<em>1st</em>':''}</b>
      ${!focus?`<span>${esc(r.cue)} · ${sideName(r.side)}</span>`:''}${samples(r)}</div>
      ${frequency(r,scope==='all')}${frequency(r.latest,scope==='latest')}
      <div>${qualifies(current(r))?`<button class="primary" data-select="${esc(selection(r))}">Rehearse ↗</button>`:''}
      ${!common(r)?`<span class="held">Comparison held · ${!r.latest.rounds?'no latest-name rounds':'small sample'}</span>`:'' }</div></article>`;
  });
  const more=entries.length>3?`<details class="more"><summary>Show ${entries.length-3} more results</summary>${entries.slice(3).join('')}</details>`:'';
  el('comparison').innerHTML=header+(entries.slice(0,3).join('') || '<p>No observations for these filters.</p>')+more;
}
function tab(spot,op=false) {
  el('operators').hidden=!op;
  el('op-tab').setAttribute('aria-pressed',op);
  el('spots').hidden=!spot;
  el('ranks').hidden=spot||op;
  el('rank-tab').setAttribute('aria-pressed',!spot&&!op);
  el('spot-tab').setAttribute('aria-pressed',spot);
  updateHeading();
  for (const key of ['map','side','ability']) el(key).disabled=op && key==='ability';
}
// The base outline and 5 m count squares share the same projection.
// Turn the axes so the defending spawn is above the attacking spawn.
function chart(cells, shared=null) {
  const map=el('map').value, mask=footprints[map];
  if (!mask) return '<p>Map context unavailable.</p>';
  const small=!!shared;
  const w=small?336:526, h=small?196:254;
  const {project,pitch:step,defense,attack,sites}=projection(mask,w,h);
  const pitch=step*castSize;
  const area=outlinePaths(mask,{project});
  const inside=c=>insideFrame(c,mask);
  const visible=cells.filter(inside);
  const outside=cells.filter(c=>!inside(c)).reduce((sum,c)=>sum+c.reviews.length,0);
  const points=visible.map(c=>project(c.x/cellCm,c.y/cellCm));
  const sharedPoints=shared?shared.filter(inside).map(c=>project(c.x/cellCm,c.y/cellCm)):points;
  const taken=[],leaders=[],labels=[];
  // Keep counts readable even for adjacent cells. A displaced badge has a
  // solid leader back to the exact square. Never jitter the observations.
  function badge(point,word,kind,ink,preferred=point) {
    const [x,y]=point, bw=kind==='spawn'?136:kind==='site'?22:word.length>1?34:24;
    const bh=kind==='spawn'?21:kind==='site'?22:24;
    let at;
    for (let r=0;r<w&&!at;r+=5) {
      for (let k=0;k<16;k++) {
        const angle=k*Math.PI/8-Math.PI/2;
        const a=preferred[0]+Math.cos(angle)*r,b=preferred[1]+Math.sin(angle)*r;
        if (a<bw/2+2 || a>w-bw/2-2 || b<bh/2+2 || b>h-bh/2-2) continue;
        if (taken.some(([u,v,m,n])=>Math.abs(u-a)<(bw+m)/2+3 && Math.abs(v-b)<(bh+n)/2+3)) continue;
        if ((kind==='count'?points:sharedPoints).some(p=>p!==point && Math.abs(p[0]-a)<bw/2+5 && Math.abs(p[1]-b)<bh/2+5)) continue;
        at=[a,b];break;
      }
    }
    if (!at) return;
    const [a,b]=at;
    taken.push([a,b,bw,bh]);
    if (Math.hypot(a-x,b-y)>2) leaders.push(`<path d="M${x} ${y}L${a} ${b}" stroke="${ink}" stroke-width="1.6" ${kind==='count'?'':'stroke-dasharray="3 3"'}/>`);
    labels.push(`<g class="${kind}" transform="translate(${a},${b})">
      <rect x="${-bw/2}" y="${-bh/2}" width="${bw}" height="${bh}" rx="${kind==='site'?11:5}"
        stroke="${kind==='count'?'#0a151e':ink}" fill="${kind==='count'?ink:'#101c27'}"/>
      <text text-anchor="middle" y="6">${word}</text></g>`);
  }
  sites.forEach((site,i)=>badge(project(...site),'ABC'[i],'site','#b1c9d8'));
  badge(project(...defense),'Defenders start','spawn','#92b1c5',[72,16]);
  badge(project(...attack),'Attackers start','spawn','#92b1c5',[w-72,h-16]);
  const marks=visible.map((c,i)=>{
    const point=points[i],n=c.reviews.length;
    const ink=n===cells[0].reviews.length?'#ff9875':'#a7e9d3';
    badge(point,String(n),'count',ink);
    return `<rect class="observation" data-position="(${c.x}, ${c.y}) cm"
      x="${point[0]-pitch/2}" y="${point[1]-pitch/2}" width="${pitch}" height="${pitch}"
      fill="${ink}" stroke="#101c27"><title>${n} in this square</title></rect>`;
  });
  return `<svg class="terrain" viewBox="0 0 ${w} ${h}" role="img"
    aria-label="${esc(title(map))}. Approximate sites and spawn sides. Counts in 5 m squares: ${cells.map(c=>c.reviews.length).join(', ')}.">
    <g ${small?'':'id="frame"'}><path d="${area}" fill="#405f73" fill-rule="evenodd" stroke="#87aab9" stroke-width=".85"/></g>
    ${leaders.join('')}${marks.join('')}${labels.join('')}</svg>`+
      (outside?`<p>${outside} outside the map · included in totals</p>`:'');
}
function reviews(list) {
  const groups=new Map();
  for (const r of list) {
    const k=`${rival(r.series)} · #${r.series} · Map ${r.map}`;
    if (!groups.has(k)) groups.set(k,[]);
    groups.get(k).push(r.round);
  }
  return [...groups].map(([k,rounds])=>`<div>${esc(k)} · Rounds ${esc(rounds.join(', '))}</div>`).join('');
}
function pairPanel(d) {
  const refs=d.cells.flatMap((c,i)=>c.reviews.map(r=>({r,i})));
  const pick=(id,label,items)=>`<div class="pick">
    <label>${label} · ${items.length}/${d.rate.hits} uses
      <select id="${id}">${items.map(({r},j)=>`<option value="${j}">${esc(rival(r.series))} · ${esc(title(el('map').value))} · Round ${r.round} · #${esc(r.series)}</option>`).join('')}</select>
    </label><p id="${id}-source"></p></div>`;
  return `<section id="pair-panel" hidden>
    <div class="headline"><h2>${esc(report.team.name)} · ${esc(title(el('map').value))} · ${esc(title(d.ability))}</h2><button id="close-pair">Back to positions</button></div>
    <div class="pair-fields">${pick('repeat','Repeat position',refs.filter(v=>!v.i))}
      ${pick('exception','Exception',refs.filter(v=>v.i))}</div>
    <label>${d.ability==='spycam'?'Did both cameras watch the same lane?':'Did both uses affect the same lane?'}
      <select id="finding"><option value="">Choose what you saw…</option><option value="Same">Confirmed · same lane</option>
      <option value="Different">Different lanes</option><option value="Unknown">Unknown · awaiting film review</option></select></label>
    <p>Choose <b>Unknown</b> to practice timing before film review. The caster’s position cannot confirm the sightline.</p>
    <div class="pair-fields"><label><input type="checkbox" id="verified"> I found the repeat position on film</label>
      <input type="text" id="cell-label" disabled maxlength="48" placeholder="Optional name for the repeat position" aria-label="Verified repeat position name"></div>
    <button class="primary" id="send-pair" disabled>Bring both rounds to rehearsal ↗</button></section>`;
}
// Each block is one use for small samples. Large samples keep exact fractions.
function distribution(d, leaders) {
  const hits=d.rate.hits, best=d.cells[0]?.reviews.length||0;
  if (!best) return '<p>No player positions available.</p>';
  const other=hits-best*leaders-d.missing.length;
  const part=(name,n,style)=>`<div class="part ${style}"><div><strong>${n}/${hits}</strong> ${name}</div>
    ${hits<=32?`<div class="blocks" aria-hidden="true">${'<i></i>'.repeat(n)}</div>`:`<progress aria-label="${name}" max="${hits}" value="${n}"></progress>`}</div>`;
  return (leaders>1?part('across '+leaders+' tied spots · '+best+' each',best*leaders,'repeat'):part('in the same spot',best,'repeat'))+
    (leaders===1||other?part(d.cells.length>2?'in other spots':'elsewhere',other,'other'):'')+
    (d.missing.length?part('without a position',d.missing.length,'missing'):'');
}
function showSpots() {
  const d=locations.find(s=>s.ability===el('ability').value);
  if (!d) {el('spots').textContent='No Sentinel abilities recorded in the first second.';updateHeading();return;}
  const {hits,rounds,repeats,series}=d.rate, linked=hits-d.missing.length;
  const best=d.cells[0], count=best?.reviews.length||0;
  const leaders=d.cells.filter(c=>c.reviews.length===count).length;
  const spotSeries=new Set(best?.reviews.map(r=>r.series)).size;
  const stable=d.concentrated && d.drops.every(v=>v.outcome==='kept');
  const meeting=report.meetings.find(m=>spotScope==='all'||m.name===report.team.name);
  const context=meeting?('Faced '+meeting.rival+' · #'+meeting.series+' · '+meeting.maps.map(title).join(' / ')):'';
  const canPair=stable && qualifies(d.rate) && d.cells.length>1;
  const verdict=!rounds?'No rounds in scope':!hits?'No uses in the first second':!best?'No player positions available':
    stable?`${count}/${hits} uses from one spot`:`No clear position${leaders>1?' · '+leaders+' tied spots':''}`;
  const fraction=(n,k)=>k?n+'/'+k:'—';
  const ability=title(d.ability), side=el('side').value==='defender'?'defensive':'attacking';
  el('spots').innerHTML=`<section id="cell-panel">
    <div class="headline"><div><h2>${verdict}</h2>
      <p>${esc(ability)} used in ${fraction(hits,rounds)} ${side} rounds across ${fraction(repeats,series)} series with a use${best && leaders===1?'<br><b>Same spot in '+fraction(count,rounds)+' rounds · '+fraction(spotSeries,series)+' series</b>':''}</p></div>
      <div class="scope-box"><p>${report.team.series} total series → ${series} in this selection</p><div class="switch">${['all','latest'].map(s=>`<button data-layer="${s}" aria-pressed="${spotScope===s}">${s==='latest'?'Latest team name':'All team names'}</button>`).join('')}</div></div></div>
    <div class="atlas"><div class="plot">${best?chart(d.cells):''}<p>Player position only · Device placement unknown</p></div>
      <div class="cells">${distribution(d,leaders)}
        ${canPair?'<button class="primary" id="review-pair">Compare two rounds →</button>':
          '<p>'+ (stable?'No pair of rounds to compare.':'A spot needs a majority and at least 3 uses across 2 series after each check.')+'</p>'}</div></div>
    ${hits?stability(d.drops,null,null,hits):''}
    <details class="coordinates"><summary>Rounds & coordinates · ${fraction(linked,hits)} located · ${fraction(d.missing.length,hits)} missing</summary>
      <p>Site and spawn labels are approximate. Shading shows the main connected area across all matches. Estimated centers of 5 m squares in centimetres. Only unique matches with verified position quality are shown.</p>
      ${d.cells.map((c,i)=>`<div><b>Spot ${i+1} · (${c.x}, ${c.y}) · ${c.reviews.length}/${hits} uses</b>${reviews(c.reviews)}</div>`).join('')}
      ${d.missing.length?'<div>Missing'+reviews(d.missing)+'</div>':''}</details>
    <div class="matchup">${esc(context)}</div>
    </section>${canPair?pairPanel(d):''}`;
  updateHeading();
  if (!canPair) return;
  const open=show=>{el('cell-panel').hidden=show;el('pair-panel').hidden=!show;updateHeading();window.scrollTo(0,0);};
  for (const [id,rounds] of [['repeat',best.reviews],['exception',d.cells.slice(1).flatMap(c=>c.reviews)]]) {
    const select=el(id);
    select.onchange=()=>{el(id+'-source').textContent=refText(rounds[select.selectedIndex]);};
    select.onchange();
  }
  el('review-pair').onclick=()=>open(true);
  el('close-pair').onclick=()=>open(false);
  el('finding').onchange=()=>el('send-pair').disabled=!el('finding').value;
  el('verified').onchange=()=>{el('cell-label').disabled=!el('verified').checked; if (!el('verified').checked) el('cell-label').value='';};
  el('send-pair').onclick=()=>{
    const film={repeat:best.reviews[el('repeat').selectedIndex],exception:d.cells.slice(1).flatMap(c=>c.reviews)[el('exception').selectedIndex],
      finding:el('finding').value,verified:el('verified').checked,label:el('cell-label').value};
    act('select',{selection:[report.team.id,el('map').value,el('side').value,d.ability].join('/')+(spotScope==='latest'?'/latest':''),film});
  };
}
const filters=['map','side','ability'];
let opScope, opData, priorSentinel;
function openOperators() {
  if (!el('operators').hidden) return;
  const fromSpots=!el('spots').hidden;
  if (!fromSpots) rankFilters=filters.map(k=>[el(k).innerHTML,el(k).value]);
  priorSentinel=fromSpots?el('ability').value:null;
  const maps=[...new Set(report.rows.map(r=>r.map))].sort();
  opScope=fromSpots?spotScope:scope;
  const selected=el('map').value;
  el('map').innerHTML=maps.map(v=>`<option value="${esc(v)}">${esc(title(v))}</option>`).join('');
  if (selected) el('map').value=selected;
  el('side').value ||= 'defender';
  if (!el('side').options[0].value) el('side').options[0].disabled=true;
  el('ability').innerHTML='<option>Operator</option>';
  tab(false,true);
  loadOperators();
}
async function loadOperators() {
  const id=++requestId, panel=el('operators'), map=el('map').value, side=el('side').value;
  opData=null;
  panel.innerHTML='<p class="loading">Counting Operator rounds…</p>';
  updateHeading();
  const coverage=report.rows.find(r=>r.map===map && r.side===side);
  if (!coverage) {
    panel.textContent='No eligible rounds on this side.';
    return;
  }
  try {
    const query=new URLSearchParams({team:report.team.id,map,side,scope:opScope});
    const response=await fetch('/api/operator?'+query);
    if (!response.ok) throw Error();
    const data=await response.json();
    if (id!==requestId) return;
    opData=data;
    const leader=data.players.find(p=>p.player===data.leader);
    const choices=data.players.map(p=>`<option value="${esc(p.player)}">${esc(p.name)} · ID ${esc(p.player)} · ${p.opening.count}/${data.rounds} starts</option>`).join('');
    panel.innerHTML=`<div class="op-tools">
      <div><div class="kicker">Most Operator starts</div><h2>${leader?esc(leader.name)+' · '+leader.opening.count+'/'+data.rounds: data.players.some(p=>p.opening.count)?'Tied · no sole leader':'No observed holder'}</h2></div>
      ${choices?'<label>Player · starts / rounds<select id="shooter">'+choices+'</select></label>':''}
      <div class="scope-box"><p>${report.team.series} total series → ${(opScope==='latest'?coverage.latest:coverage).series} in this selection</p><div class="switch">${['all','latest'].map(s=>`<button data-op="${s}" aria-pressed="${opScope===s}">${s==='latest'?'Latest team name':'All team names'}</button>`).join('')}</div></div></div>
      <div id="op-cards"></div>`;
    if (choices) {
      el('shooter').onchange=drawOperator;
      drawOperator();
    } else el('op-cards').textContent=data.rounds?`No Operator starts or hits observed in ${data.rounds} rounds. No reliable spot.`:'No eligible rounds in this scope. No reliable spot.';
  } catch {
    if (id===requestId) panel.innerHTML='Operator evidence unavailable. <button id="reload-op">Retry</button>';
  }
}
function drawOperator() {
  const player=opData.players.find(p=>p.player===el('shooter').value);
  const buckets=[player.opening,player.first20,player.second20];
  const refs=items=>items.map(r=>esc(refText(r.ref))+(r.ms<0?'':' · +'+(r.ms/1000).toFixed(3)+'s')+
    (rival(r.ref.series)?' <b>vs '+esc(rival(r.ref.series))+'</b>':'')).join('<br>');
  const coord=c=>`(${c.x}, ${c.y}) cm`;
  const unique=[...new Set([...player.first20.cells,...player.second20.cells,...player.opening.cells].map(coord))];
  const cards=buckets.map((b,i)=>{
    const best=b.cells[0], tied=best && best.reviews.length===b.cells[1]?.reviews.length;
    const diagram=best?chart(b.cells,buckets.flatMap(bucket=>bucket.cells)):
      '<div class="op-empty">No located observations</div>';
    const held=b.stable?'Stable spot':'No reliable spot';
    const label=['Round start','0–20 seconds','20–40 seconds'][i];
    // Show the per-square breakdown only when every hit has a location.
    const breakdown=i && tied && !b.missing.length && b.cells.length<=5
      ? b.cells.map(c=>c.reviews.length).join(' + ')+' = '+b.count+'　·　' : '';
    return `<section class="op-card"><h3>${label} <span class="op-rate">${i?'First hit':'Carrying'} <strong>${b.count}/${opData.rounds}</strong></span></h3>
      ${diagram}
      <div class="op-cell">${breakdown}${best?`${best.reviews.length}/${b.count} ${tied?'per tied spot':'in one 5 m spot'}`:'No position to compare'}</div>
      <details><summary>Rounds & coordinates · ${b.count}/${opData.rounds}</summary>
          ${b.cells.map(c=>`<p class="op-ref"><b>Spot ${unique.indexOf(coord(c))+1} · ${c.reviews.length}/${b.count} · ${coord(c)}</b><br>${refs(c.reviews)}</p>`).join('')}
        ${b.missing.length?`<p>Missing · ${b.missing.length}/${b.count}<br>${refs(b.missing)}</p>`:''}</details>
      <details class="op-check"><summary>${held} · ${b.drops.filter(d=>d.passed).length}/${b.drops.length} checks</summary>
        <p>${best?'Original spot '+coord(best):'No position found'} · ${b.concentrated?'passes':'held'} before omissions. Each row removes all maps in one series.</p>
        <div class="scroll"><table><thead><tr><th>Omitted series</th><th>Rounds left / original</th><th>In spot / ${i?'hits':'starts'} left</th><th>Series with spot / series left</th><th>Decision</th></tr></thead>
        <tbody>${b.drops.map(d=>`<tr><td>#${esc(d.series)} ${esc(rival(d.series))}${!i && b.count===d.bucketCount?' <strong>· 0 starts</strong>':''}</td><td>${d.rounds}/${opData.rounds}</td>
          <td>${d.bucketCount?d.cellCount+'/'+d.bucketCount+' · '+(100*d.cellCount/d.bucketCount).toFixed(1)+'%':'No observations'}</td><td>${b.drops.length>1?d.cellSeries+'/'+(b.drops.length-1):'None left'}</td>
          <td>${d.passed?'Pass':'Held'}</td></tr>`).join('')}</tbody></table></div></details></section>`;
  });
  el('op-cards').innerHTML=`<div class="op-grid">${cards.join('')}</div>
    <div id="op-compare"></div>
    <details id="op-method"><summary>How to read the maps & checks</summary>
    <p>Orange marks the most frequent spots. White outlines the selected spot. Each window counts the first hit per round. Shading shows the main connected area where players stood in all matches. Site and spawn labels are approximate.</p>
    <p>Each spot is a 5 m square (cell). The second window includes 20 seconds and excludes 40 seconds. Hits cannot establish how long someone stayed or what they saw. All charts use the same scale. Stability requires 12+ rounds, 3+ observations in the same cell across 2+ series and a strict majority, also after removing each series. Missing positions stay in the denominator. Starts count living players with an equipped Operator at freeze end. Hits include later pickups.</p></details>`;
  updateHeading();
  if (!unique.length) return;
  el('op-compare').innerHTML=`<label>Compare a spot <select id="op-coordinate">${unique.map((k,i)=>`<option value="${k}">Spot ${i+1}</option>`).join('')}</select></label>
    <output id="op-cross" aria-live="polite"></output>`;
  function compare() {
    const key=el('op-coordinate').value;
    for (const svg of document.querySelectorAll('.op-card .terrain')) {
      const labels=svg.querySelectorAll('.count');
      svg.querySelectorAll('.observation').forEach((cell,i)=>{
        const selected=cell.dataset.position===key;
        cell.classList.toggle('compared',selected);
        labels[i]?.classList.toggle('selected',selected);
      });
    }
    el('op-cross').textContent=buckets.map((b,i)=>{
      const hits=b.cells.find(c=>coord(c)===key)?.reviews.length||0;
      return ['Starts','0–20s','20–40s'][i]+' · '+(b.count?hits+'/'+b.count:'no sample');
    }).join('　 /　 ');
  }
  el('op-coordinate').onchange=compare;
  compare();
}
function openSpots() {
  if (!el('spots').hidden) return;
  const fromOperators=!el('operators').hidden;
  if (!fromOperators) rankFilters=filters.map(k=>[el(k).innerHTML,el(k).value]);
  const maps=[...new Set(report.rows.map(r=>r.map))].sort();
  const ability=fromOperators && priorSentinel ? priorSentinel : report.rows.find(r=>r.cue===rankFilters[2][1])?.ability;
  const demo=report.team.id==='55796'&&!el('map').value&&!report.sentinels.includes(ability);
  spotScope=fromOperators?opScope:demo?'latest':scope;
  function choices(id,values,value,label=title) {
    el(id).innerHTML=values.map(v=>`<option value="${esc(v)}">${esc(label(v))}</option>`).join('');
    if (values.includes(value)) el(id).value=value;
  }
  choices('map',maps,demo?'haven':el('map').value);
  choices('side',['defender','attacker'],el('side').value,sideName);
  choices('ability',report.sentinels,ability);
  tab(true);
  loadSpots();
}
function openRanks() {
  if (!el('ranks').hidden) return;
  ++requestId;
  filters.forEach((k,i)=>{el(k).innerHTML=rankFilters[i][0];el(k).value=rankFilters[i][1];});
  tab(false);
  drawReport();
}
async function loadSpots() {
  const id=++requestId;
  locations=null;
  el('spots').replaceChildren();
  updateHeading();
  if (!report.sentinels.length || !report.rows.some(r=>r.map===el('map').value && r.side===el('side').value)) {
    el('spots').textContent='No rounds to compare here. Try another map or side.';
    return;
  }
  el('spots').innerHTML=`<p class="loading">${findingPositions}</p>`;
  try {
    const query=new URLSearchParams({team:report.team.id,map:el('map').value,side:el('side').value,scope:spotScope});
    const resp=await fetch('/api/positions?'+query);
    if (!resp.ok) throw Error();
    const data=await resp.json();
    if (id===requestId) { locations=data;showSpots(); }
  } catch {
    if (id===requestId) el('spots').innerHTML='Position evidence unavailable. <button id="reload-spots">Retry</button>';
  }
}
function waiting(text, total) {
  updateHeading();
  el('scouting-results').hidden=true;
  el('scouting-status').hidden=false;
  const practice = !state.conditions.id.includes('/');
  el('scouting-status').innerHTML=`<div class="count-panel">
    <div>
      <div class="kicker">Opponent scouting</div>
      <h2 class="loading">${esc(text)}</h2>
      ${total ? `<progress id="series-progress" max="${total}" value="0" aria-label="Series read"></progress>
        <p id="series-count">0 / ${total} series read</p>` : ''}
    </div>
    <div class="practice-next">
      <div class="path" aria-hidden="true"><b>Write a call</b><span>→</span><b>Take turns</b><span>→</span><b>Compare</b></div>
      <h2>${practice?'Try standalone practice while you wait':'Resume your rehearsal'}</h2>
      <p>${practice?'Start a practice round without match data.':'Your selected rounds and draft are still here.'} Scouting continues in the background.</p>
      <button class="primary" id="practice-now">${esc(el('practice').textContent)}</button>
    </div></div>`;
  el('practice-now').onclick=()=>el('practice').click();
  for (const k of ['side','ability','map']) el(k).disabled=true;
}
async function loadTeam() {
  openRanks();
  const id=++requestId;
  report=null;
  el('spots').replaceChildren();
  el('comparison').replaceChildren();
  const team=el('team').value;
  const selected=el('team').selectedOptions[0];
  waiting('Reading '+selected.dataset.name+' matches',Number(selected.dataset.series));
  try {
    let data;
    while (id===requestId) {
      const response=await fetch('/api/scouting?team='+encodeURIComponent(team)+'&poll=1');
      if (!response.ok) throw Error();
      data=await response.json();
      if (id!==requestId) return;
      if (response.status!==202) break;
      el('series-progress').value=data.read;
      el('series-count').textContent=data.read+' / '+data.total+' series read'+
        (data.read===data.total?' · Preparing report…':'');
      await new Promise(resolve=>setTimeout(resolve,1500));
    }
    if (id!==requestId) return;
    report=data;
    const demo=data.team.id==='55796';
    scope='all';
    el('map').innerHTML=options(data.rows.map(r=>r.map),'All maps');
    el('side').value=demo?'defender':'';
    el('ability').innerHTML=options(data.rows.map(r=>r.cue),'All abilities');
    if (demo) el('ability').value='Haunt';
    el('spot-tab').hidden=false;
    el('scouting-context').textContent=`${data.included}/${data.total} maps · ${data.rounds} eligible rounds · ${data.invalid}/${data.total} invalid · ${data.mismatched}/${data.total} inconsistent`+
      (data.aliases.length?'   /   Earlier names: '+data.aliases.join(', ')+' · rosters may vary':'');
    tab(false);
    drawReport();
    el('scouting-status').hidden=true;
    el('scouting-results').hidden=false;
  } catch {
    if (id===requestId) el('scouting-status').innerHTML='Incomplete evidence. No calls ranked. <button id="reload-team">Retry</button>';
  }
}
async function showScouting() {
  const id=++requestId;
  waiting('Loading the team index…');
  try {
    const response=await fetch('/api/scouting');
    if (!response.ok) throw Error();
    const teams=await response.json();
    if (id!==requestId) return;
    el('team').innerHTML=teams.map(t=>`<option value="${esc(t.id)}" data-name="${esc(t.name)}" data-series="${t.series}">${esc(t.name)} · ID ${esc(t.id)} · ${t.series} series</option>`).join('');
    el('team').disabled=false;
    const saved=state.conditions.id.split('/')[0];
    el('team').value=teams.some(t=>t.id===saved)?saved:'55796';
    await loadTeam();
  } catch {
    if (id!==requestId) return;
    el('scouting-status').innerHTML='Index unavailable. Practice is still available. <button id="reload-index">Retry</button>';
  }
}
el('team').onchange=loadTeam;
for (const name of filters) el(name).onchange=()=>{
  if (!el('operators').hidden) loadOperators();
  else if (el('spots').hidden) drawReport();
  else if (name==='ability' && locations) showSpots();
  else loadSpots();
};
el('practice').onclick=()=>{setMode(false);window.scrollTo(0,0);};
el('back').onclick=()=>{setMode(true);if (!report && !el('practice-now')) showScouting();};
document.querySelector('.scouting').addEventListener('click',event=>{
  const b=event.target.closest('button');
  if (!b||busy) return;
  if (b.id==='reload-index') return showScouting();
  if (b.id==='reload-team') return loadTeam();
  if (b.id==='op-tab') return openOperators();
  if (b.id==='reload-op') return loadOperators();
  if (b.dataset.op) {opScope=b.dataset.op;return loadOperators();}
  if (b.id==='spot-tab') return openSpots();
  if (b.id==='reload-spots') return loadSpots();
  if (b.dataset.layer) {spotScope=b.dataset.layer;return loadSpots();}
  if (b.id==='rank-tab') return openRanks();
  if (b.dataset.scope) {scope=b.dataset.scope;drawReport();}
  if (b.dataset.select && (report && !b.closest('[hidden]'))) act('select',{selection:b.dataset.select});
});

function roomPanel() {
  const waiting=role=>`<div class="seat">${sealed(role)}
    <button type="button" data-copy="${role}">Copy ${roleName(role)} link</button></div>`;
  return `${callCard()}<div class="room-head"><h2>Room <b id="code">${esc(state.invites.code)}</b></h2>
    <span>One device per link · 60 min max</span></div>
    ${waiting('A')}${waiting('B')}
    ${state.phase==='LOCKED'?'<button class="primary reveal-button" data-action="reveal">Reveal both answers ↗</button>':
      '<p class="awaiting">Reveal opens when both players lock.</p>'}
    <button class="link" data-action="end">Close room & return to setup</button>`;
}
async function copyInvite(button) {
  const role=button.dataset.copy;
  const url=location.origin+'/join#'+(role==='A'?state.invites.entry:state.invites.cover);
  try {
    await navigator.clipboard.writeText(url);
    button.textContent='Copied · '+roleName(role);
  } catch {
    window.prompt('Copy this private '+roleName(role)+' link',url);
  }
}
let coachTimer;
function scheduleCoachPoll() {
  clearTimeout(coachTimer);
  if (!recovering && (state?.phase==='REVEALED' ? !state.conditions.heatPending : !state?.invites)) return;
  coachTimer=setTimeout(async()=>{
    const before=state, pending=recovering;
    const deadline=pollDeadline();
    try {
      const r=await fetch('/api/state',{cache:'no-store',headers:{'X-Rehearsal':windowId},signal:deadline.signal});
      if (!r.ok) throw Error();
      const next=await r.json();
      if (busy || state!==before || pending!==recovering) return;
      if (pending) {
        const {action,error}=pending;
        recovering=undefined;
        rejection=error || '';
        if (next.revision!==before.revision || next.phase!==before.phase ||
            next.attempt!==before.attempt || next.conditions.id!==before.conditions.id) {
          // A different writer advanced the room. Our rejected draft was never saved.
          if (error) {
            state=next;
            render();
            notice(error);
          } else acceptSave(action,next);
        } else {
          if (action==='draft') render();
          notice(error || 'Could not save. Try again.');
          stage.querySelectorAll('button').forEach(button => button.disabled=false);
        }
        return;
      }
      notice(rejection);
      if (next.revision!==before.revision || (before.invites && !next.invites)) {
        state=next;
        render();
        if (before.invites && !next.invites) notice('Room closed. Start another rehearsal to invite players.');
      } else updateHeat(next);
    } catch {
      if (!busy && state===before) notice(pending?.error || rejection || 'Connection lost. Reconnecting to your room…');
    } finally {
      deadline.clear();
      scheduleCoachPoll();
    }
  },1200);
}
