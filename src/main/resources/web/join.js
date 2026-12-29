'use strict';

const player = document.body.classList.contains('player');
let state;
let busy = false;
const el = id => document.getElementById(id);
const stage = el('stage');
// The judge and both players share the same polling deadline, including on
// browsers that support AbortController but lack AbortSignal.timeout.
function pollDeadline(ms=15000) {
  const controller=new AbortController();
  const id=setTimeout(()=>controller.abort(),ms);
  return {signal:controller.signal,clear:()=>clearTimeout(id)};
}
function notice(message) { el('notice').textContent = message; }
const escapeHtml = value => String(value ?? '').replace(/[&<>"']/g, ch => ({
  '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
}[ch]));
const roleName = role => role === 'A' ? 'Entry' : 'Cover';
function practiceLabel(c) {
  const name=c.brief?.practiceSpot;
  if (!name) return '';
  const key=name.toLowerCase();
  return `<div class="practice-label ${key}">Assumed +1 s drill, not match time <strong>${name} · Round ${esc(c.film[key].round)}</strong></div>`;
}
function callCard() {
  return `<div class="call-card">
    ${practiceLabel(state.conditions)||'<span class="section-label">Coach’s call</span>'}<blockquote>“${escapeHtml(state.call)}”</blockquote>
  </div>`;
}

function sealed(role) {
  const locked = role === 'A' ? state.lockedA : state.lockedB;
  return `<div class="sealed" data-sealed="${role}">
    <span class="role-square">${role}</span><strong>${roleName(role)}</strong>
    <span class="seal-mark">${locked ? '▣ Locked' : '○ Awaiting answer'}</span>
  </div>`;
}

function answerForm(role) {
  const fields = [
    ['signal', 'What tells you to move?', state.conditions.triggers],
    ['timing', `When ${esc(state.conditions.cue)} appears (+1s)`, ['Go now', 'Hold']]
  ];
  return `${callCard()}
    ${player ? `<p class="assumption">+1s · ${esc(state.conditions.cue)} appears after round start.<br>${confirmation(state.conditions)}</p>` : ''}
    <div class="answer-heading">
      <div><span class="role-square">${role}</span><h2>${roleName(role)}’s answer</h2></div>
      <span class="privacy-tag">Private until reveal</span>
    </div>

    <div class="answer-body">${pinPicker(roleName(role),state.ownAnswer?.pin)}
    <div class="choices">${fields.map(([key, label, options]) => {
      const answer = state.ownAnswer?.[key];
      return `<fieldset>
        <legend>${label}</legend><div class="option-row">
          ${options.map(value => `<button type="button" data-key="${key}" data-value="${escapeHtml(value)}"
            class="option ${answer === value ? 'selected' : ''}" aria-pressed="${answer === value}">
            ${escapeHtml(value)}<span aria-hidden="true">${answer === value ? '●' : '○'}</span>
          </button>`).join('')}
          <button type="button" data-key="${key}" data-value="" class="unknown ${!answer ? 'chosen' : ''}" aria-pressed="${!answer}">Unknown</button>
        </div>
      </fieldset>`;
    }).join('')}</div></div>
    <div class="lock-row"><span>Leave unsure answers as Unknown.</span>
      <button class="primary" data-action="lock">Lock my answers <span>▣</span></button>
    </div>
    ${player ? '' : sealed(role === 'A' ? 'B' : 'A')}`;
}

const refText = r => `Map ${r.map} · Round ${r.round} · #${r.series}`;
function filmText(c) {
  if (c.brief) return roundCard(c);
  const f=c.film;
  if (!f) return '';
  const lane=c.cue==='Spycam'?'Same lane in view?':'Same lane affected?';
  return `<div class="film"><span><b>Repeat</b> ${esc(refText(f.repeat))}</span> <span><b>Exception</b> ${esc(refText(f.exception))}</span><br>
    ${lane} <b>${esc(f.finding)}</b>${f.label?' · Repeat spot · '+esc(f.label):''}</div>`;
}

function outcome(grades, rows) {
  if (!grades.length) return 'No timing targets set';
  const misses=grades.filter(g=>g.result==='MISS');
  if (misses.length===2) return rows[2].status==='DIFFERENT'
    ? '× '+(rows[2].a==='Go now'?'Entry':'Cover')+' moved first · both missed'
    : '× Both missed their timing';
  if (misses.length) {
    const g=misses[0], entry=g.role==='Entry';
    const action=rows[2][entry?'a':'b'], other=rows[2][entry?'b':'a'];
    if (action==='Go now' && other==='Hold') return g.role+' moved first. '+(entry?'Cover':'Entry')+' waited.';
    return '× '+g.role+(action==='Hold'?(other==='Go now'?' held · '+(entry?'Cover':'Entry')+' moved first':' held instead of moving'):' moved too soon');
  }
  if (grades.some(g=>g.result==='UNKNOWN')) return '? Timing answer missing';
  if (grades.length===1) return '✓ '+grades[0].role+' met the only +1s target';
  return rows[2].status==='DIFFERENT'?'✓ Different roles · both met +1s targets':'✓ Both met +1s targets';
}

function scoreLine(prior, grades) {
  const score=gs=>gs.filter(g=>g.result==='MATCH').length+'/'+gs.length;
  const before=prior?.grades || [];
  const now=grades.length?score(grades)+' met':'Unscored';
  const same=before.length===grades.length && before.every((g,i)=>g.role===grades[i].role && g.expected===grades[i].expected);
  if (!prior) return [now,'Timing targets · +1s'];
  if (!grades.length || !before.length) return [now,!grades.length?'No current targets':'No previous targets'];
  if (!same) return [now,'Targets changed · +1s',false];
  return [score(before)+' → '+now,'Same targets · +1s'];
}

function receipt() {
  const rows = state.receipt, grades = state.grades || [];
  const diff = rows.filter(r=>r.status==='DIFFERENT').length;
  const unknown = rows.filter(r=>r.status==='UNKNOWN').length;
  const labels = {SAME:'Same', DIFFERENT:'Different', UNKNOWN:'Unknown'};
  const marks = {MATCH:'✓ Met', MISS:'× Missed', UNKNOWN:'? Unknown'};
  function atFour(k) {
    const decision = rows[2][k], trigger = rows[1][k];
    if (decision==='Go now') return 'Already moved';
    if (decision==='Hold' && trigger===state.conditions.triggers[1]) return 'Move on confirmation';
    return 'Unclear';
  }
  const [score,caption,compare=true]=scoreLine(state.previous,grades);
  // Only juxtapose the previous receipt when the two trials have comparable targets.
  const prior = compare ? state.previous : null;
  const change = prior ? `${prior.differences}/3 → ` : '';
  return `<article class="receipt">
    <div class="receipt-top mono"><b>CALL RECEIPT &nbsp; / &nbsp; Try ${String(state.attempt).padStart(2,'0')}</b>${practiceLabel(state.conditions)||`<span>${esc(state.conditions.cue)} · practice</span>`}<button type="button" id="replay">Replay timing ↻</button></div>
    <div class="receipt-body">${comparisonMap()}<div class="decisions">
    ${!compare ? '<div class="what-if">'+(player?'What if the coach set different targets?':'Different targets · Compare the decisions at +1s.')+'</div>' : ''}
    <div class="scores"><div><strong>${outcome(grades,rows)}</strong>
      <span><span class="difference">Answers that differ &nbsp; ${change}${diff}/3</span> <span class="unknown-score">Unknown ${prior ? prior.unknowns+'/3 → ' : ''}${unknown}/3</span></span></div>
      <div><strong>${score}</strong><span>${caption}</span></div></div>
    <p class="grade">${grades.length ? grades.map(g=>`<span class="${g.result==='MISS'?'miss':''}">${g.role} target · ${esc(g.expected)} &nbsp; <b>${marks[g.result]}</b></span>`).join('') : 'No targets locked · comparison only'}</p>
    ${prior ? `<div class="quote"><b>Try ${String(state.attempt-1).padStart(2,'0')}</b><span>${esc(prior.call)}</span></div>` : ''}
    <div class="quote"><b>Try ${String(state.attempt).padStart(2,'0')}</b><span>${esc(state.call)}</span></div>
    <table><thead><tr><th>Choices</th><th>Entry</th><th>Cover</th><th>Comparison</th></tr></thead>
      <tbody>${rows.map((r,i)=>`<tr class="${r.status.toLowerCase()}"><th>${[r.field,'Move when…','+1s · '+esc(state.conditions.cue)][i]}${player?`<span class="mobile-compare">${labels[r.status]}</span>`:''}</th>
        ${['a','b'].map((k,j)=>`<td class="${i===2&&grades.some(g=>g.role===['Entry','Cover'][j]&&g.result==='MISS')?'miss':''}">${esc(r[k])}</td>`).join('')}<td>${labels[r.status]}</td></tr>`).join('')}
        <tr class="four"><th>+4s · Cover confirms${player?'<span class="mobile-compare">Assumed</span>':''}</th><td>${atFour('a')}</td><td>${atFour('b')}</td><td>Assumed for this drill</td></tr>
      </tbody></table>
    </div></div>
    ${state.conditions.brief ? roundCard(state.conditions) : ''}
    ${!state.conditions.brief && !player ? `<div class="fine">${esc(sceneDescription(state.conditions))}</div>${filmText(state.conditions)}` : ''}

  </article>
  ${player ? '' : `<div class="revision">${coachForm(true)}<button class="link" data-action="new">Finish & scout another opening →</button></div>`}`;
}

function sceneDescription(c) {
  if (!c.id.includes('/')) return 'Practice a shared signal to move in a simulated round.';
  return c.situation.replace('All names','All team names').replace('Latest name','Latest team name').replace('series with a hit.', 'series with a use.').replace('in the repeat cell.', 'from one 5 m square.');
}
const title = s => s[0].toUpperCase() + s.slice(1);
const sideName = s => s === 'defender' ? 'Defense' : 'Attack';
const esc = escapeHtml;

// Answer strips and cast totals retain their original orientation and 5 m scale.
const cellCm = 125, castSize = 500 / cellCm;

function replay(button) {
  if (button.id==='replay') {
    const sheet = button.closest('.receipt');
    button.disabled=true;
    button.textContent='Start · standby';
    for (const second of [1,4,6]) setTimeout(()=>{
      if (!sheet.isConnected) return;
      sheet.querySelectorAll('tr').forEach(row=>row.classList.remove('now'));
      if (second<6) {
        sheet.querySelector(second===1?'tbody tr:nth-child(3)':'.four').classList.add('now');
        button.textContent=second===1?'+1s · '+state.conditions.cue:'+4s · Cover confirms';
      } else {
        button.textContent='Replay timing ↻';
        button.disabled=false;
      }
    },second*1000);
    return;
  }
}

function projection(mask,w,h,padX=36,padY=14) {
  const {turn,defense,attack,sites}=mask;
  const orient=(x,y)=>turn===1?[y,-x]:turn===2?[-x,-y]:[x,y];
  const {left,top,rows}=mask;
  const [width,height]=orient(rows[0].length,rows.length).map(Math.abs);
  const pitch=Math.min((w-padX)/width,(h-padY)/height);
  const [cx,cy]=orient(left+rows[0].length/2,top+rows.length/2);
  const project=(x,y)=>{
    const [u,v]=orient(x,y);
    return [w/2+(u-cx)*pitch,h/2+(v-cy)*pitch];
  };
  return {project,pitch,defense,attack,sites};
}

// Trace only exposed edges clockwise around occupied cells. A right turn
// at a diagonal contact keeps separate pockets separate. Inner loops wind
// in the opposite direction. Round corners between adjacent edge midpoints.
function outlinePaths({left,top,rows},{project}) {
  const stride=rows[0].length+1, steps=[1,stride,-1,-stride];
  const edges=new Set();
  rows.forEach((row,y)=>[...row].forEach((bit,x)=>{
    if(bit!=='#') return;
    const v=y*stride+x;
    if(rows[y-1]?.[x]!=='#') edges.add(v*4);
    if(row[x+1]!=='#') edges.add((v+1)*4+1);
    if(rows[y+1]?.[x]!=='#') edges.add((v+stride+1)*4+2);
    if(row[x-1]!=='#') edges.add((v+stride)*4+3);
  }));
  const xy=v=>project(left+v%stride,top+Math.floor(v/stride));
  const fmt=point=>point.map(n=>+n.toFixed(2)).join(' ');
  const mid=(a,b)=>fmt([(a[0]+b[0])/2,(a[1]+b[1])/2]);
  let area='';
  for(const start of edges){
    let edge=start;
    do {
      edges.delete(edge);
      const v=Math.floor(edge/4), dir=edge%4, end=v+steps[dir];
      const a=xy(v),b=xy(end);
      if(edge===start) area+='M'+mid(a,b);
      const next=[1,0,3].map(t=>end*4+(dir+t)%4).find(e=>e===start||edges.has(e));
      const to=mid(b,xy(end+steps[next%4]));
      area+=next%4===dir?'L'+to:'Q'+fmt(b)+' '+to;
      edge=next;
    } while(edge!==start);
    area+='Z';
  }
  return area;
}

function confirmation(c) {
  return c.cue==='Spycam' ? '+4s · Assume Cover reports the camera spot.'
    : '+4s · Assume Cover reports the threat.';
}

function mapOutline(map) {
  if(player) return state.outline;
  return typeof footprints==='undefined' ? null : footprints[map];
}

// Orange square and mint circle identify the same two caster cells on all three screens.
function roundCard(c, active=c.brief.practiceSpot) {
  const b=c.brief, f=c.film;
  const mask=mapOutline(b.map);
  const w=148,h=120;
  const frame=mask && projection(mask,w,h);
  function mark(cell,repeat) {
    const {project}=frame, pitch=frame.pitch*castSize;
    const [x,y]=project(cell.x/cellCm,cell.y/cellCm);
    const color=repeat?'#ff9875':'#a7e9d3';
    const ring=repeat?`<rect x="-6" y="-6" width="12" height="12"/>`:'<circle r="7"/>';
    const selected=active===(repeat?'Repeat':'Exception');
    return `<g data-cell="${cell.x},${cell.y}" transform="translate(${x},${y})">
      ${selected?'<circle r="10" stroke="white" fill="none" stroke-width="1.5"/>':''}
      <g stroke="#10161d" stroke-width="4" fill="none">${ring}</g>
      <g stroke="${color}" stroke-width="2" fill="none">${ring}</g>
      <rect fill="${color}" x="${-pitch/2}" y="${-pitch/2}" width="${pitch}" height="${pitch}"/></g>`;
  }
  const row=(key,name)=>`<div class="spot-ref ${key}${active===name?' selected':''}"><strong>${name}${state.phase==='REVEALED' && b.counts?' '+b.counts[key]+'/'+b.counts.uses:''}</strong> · ${esc(b[key].rival)}
    <span>${esc(refText(f[key]))}</span></div>`;
  return `<div class="film brief">
    <div class="brief-title">${esc(b.team)} · ${esc(title(b.map))} · ${sideName(b.side)} · ${esc(c.cue)}</div>
    ${mask?`<svg class="mini" viewBox="0 0 ${w} ${h}" role="img" aria-label="${esc(title(b.map))} caster positions. Square for repeat, circle for exception.">
      <path fill="#466377" stroke="#537083" stroke-width=".5" d="${outlinePaths(mask,frame)}"/>
      ${mark(b.repeat,true)}${mark(b.exception,false)}</svg>`:''}
    <div class="refs">${row('repeat','Repeat')}${row('exception','Exception')}</div>
    <div class="finding">Caster spots · ${f.finding==='Unknown'?'Lane Unknown until film review':f.finding==='Same'?'Same lane on film':'Different lanes on film'}${f.label?' · '+esc(f.label):''}</div>
  </div>`;
}

let sendSeat;
// The same projection drives the scouting chart, answer surface and receipt.
// Work in outline fractions. The frame around the diagram is never part of the distance.
const sideOf = pin => !pin ? 'Unknown' : pin.x < 1/3 ? 'Left' : pin.x < 2/3 ? 'Mid' : 'Right';
const arena = () => state.conditions.arena || state.conditions.brief?.map || state.conditions.id.split('/')[1] || 'haven';
const pinRoles = {
  Entry: ['#a7e9d3','<circle r="16"/>','<path d="M-8 2L0 -6L8 2M0 -5V9"/>'],
  Cover: ['#ff9875','<rect x="-15" y="-15" width="30" height="30" rx="3"/>',
    '<path d="M0 -9L8 -6V0Q8 6 0 10Q-8 6 -8 0V-6Z"/>'],
  Coach: ['#ffe39b','<path d="M0 -20L20 0L0 20L-20 0Z"/>','<path d="M-8 0H8M0 -8V8"/>']
};

function marker(role) {
  const [color,shape,glyph]=pinRoles[role];
  return `<g fill="${color}" stroke="#0d1922" stroke-width="2.5">${shape}</g>
    <g fill="none" stroke="#0d1922" stroke-linecap="round" stroke-linejoin="round" stroke-width="3.2">${glyph}</g>`;
}

function keyIcon(role) {
  return `<svg aria-hidden="true" viewBox="-20 -20 40 40">${marker(role)}</svg>`;
}

function mapSides() {
  if(!mapOutline(arena())) return '<span class="map-name">Outline unavailable</span>';
  return `<span class="map-name">${esc(title(arena()))}</span>
    <span class="defenders">↑ Defenders start</span><span class="attackers">↓ Attackers start</span>`;
}

function mapFrame() {
  const mask=mapOutline(arena());
  // Keep normalized pins and thirds usable without inventing terrain or sites.
  if(!mask) return {mask:null,width:240,height:240,sites:[]};
  const {rows}=mask;
  const rotated=mask.turn===1;
  const cols=rotated ? rows.length : rows[0].length;
  const lines=rotated ? rows[0].length : rows.length;
  const unit=240/Math.max(cols,lines);
  const width=cols*unit, height=lines*unit;
  return {mask,width,height,...projection(mask,width,height,0,0)};
}

function insideFrame(c,mask) {
  return mask && c.x/cellCm>=mask.left && c.x/cellCm<mask.left+mask.rows[0].length &&
    c.y/cellCm>=mask.top && c.y/cellCm<mask.top+mask.rows.length;
}

function mapDrawing(pins, showHeat=false, frame=mapFrame(), heat=[]) {
  const {width:w,height:h,project:point,sites}=frame;
  const area=frame.mask ? outlinePaths(frame.mask,frame) : '';
  const dots=Object.entries(pins).filter(([,pin])=>pin).map(([role,pin])=>({role,x:pin.x*w,y:pin.y*h}));
  const max=Math.max(1,...heat.map(c=>c.count));
  const cells=heat.map(c=>{
    const [x,y]=point(c.x/cellCm,c.y/cellCm);
    const weight=Math.sqrt(c.count/max), unit=frame.pitch*castSize;
    return `<g data-count="${c.count}" transform="translate(${x} ${y})" fill="#ffd583">
      <title>${c.count} recorded uses in this square</title>
      <circle r="${unit*(.8+weight*1.5)}" opacity="${.09+weight*.18}"/>
      <rect x="${-unit/2}" y="${-unit/2}" width="${unit}" height="${unit}" opacity="${.44+weight*.54}"/></g>`;
  }).join('');
  // Site letters stay at the observed plant centers. Move role badges
  // instead, leaving the precise answer at the end of each leader.
  const letters=sites.map(site=>point(...site));
  const labels=letters.map(([x,y],i)=>{
    // Preserve an exact white anchor even when a player taps a letter.
    const anchor=dots.some(d=>Math.hypot(d.x-x,d.y-y)<18);
    const shift=anchor ? (y>h/2?-23:23) : 0;
    letters[i]=[x,y+shift];
    return `<text class="site-name" text-anchor="middle" x="${x}" y="${y+shift+7}">${'ABC'[i]}</text>`;
  }).join('');
  const taken=[];
  function free(x,y,gap) {
    return x>=0 && x<=w && y>=0 && y<=h &&
      letters.every(([a,b])=>Math.hypot(a-x,b-y)>=30) &&
      taken.every(([a,b])=>Math.hypot(a-x,b-y)>=gap);
  }
  function offset(x,y,allowCenter) {
    if(allowCenter && free(x,y,39)) return [0,0];
    for(let r=38;r<Math.hypot(w,h);r+=12) {
      for(let i=0;i<16;i++) {
        const dx=Math.round(Math.sin(i*Math.PI/8)*r),dy=Math.round(-Math.cos(i*Math.PI/8)*r);
        if(free(x+dx,y+dy,39) && dots.every(d=>Math.hypot(d.x-x-dx,d.y-y-dy)>=32)) return [dx,dy];
      }
    }
    return [0,0];
  }
  const badges=dots.map(({role,x,y})=>{
    const close=dots.some(d=>d.role!==role && Math.hypot(d.x-x,d.y-y)<39);
    const [dx,dy]=offset(x,y,!close);
    taken.push([x+dx,y+dy]);
    return [`<path d="M${x} ${y}l${dx} ${dy}" stroke="${pinRoles[role][0]}" stroke-width="2"/>
        <circle cx="${x}" cy="${y}" r="4.5" fill="white" stroke="#0d1922" stroke-width="2"/>`,
      `<g data-pin="${role}" transform="translate(${x} ${y})"><title>${role} · ${sideOf(pins[role])}</title>
        <g transform="translate(${dx} ${dy})">${marker(role)}</g></g>`];
  });
  // Never draw the previous trial in a coach draft or private answer.
  const trails=showHeat ? ['Entry','Cover'].map(role=>{
    const prior=state.previous?.[role.toLowerCase()];
    if(!prior) return '';
    const x=prior.x*w,y=prior.y*h, now=pins[role], color=pinRoles[role][0];
    const [dx,dy]=offset(x,y,dots.every(d=>Math.hypot(d.x-x,d.y-y)>30));
    taken.push([x+dx,y+dy]);
    const line=now?`<path d="M${x} ${y}L${now.x*w} ${now.y*h}" stroke-dasharray="4 4"/>`:'';
    const arrow=now && Math.hypot(now.x*w-x,now.y*h-y)>48 ?
      `<path transform="translate(${(x+now.x*w)/2} ${(y+now.y*h)/2}) rotate(${Math.atan2(now.y*h-y,now.x*w-x)*180/Math.PI})"
        d="M-5 -5L2 0L-5 5" stroke-linejoin="round" fill="none"/>` : '';
    return `<g data-previous="${role}" opacity=".66">
      <title>Previous ${role} · ${sideOf(prior)}</title>
      <g stroke="${color}" stroke-width="2.5">${line}${arrow}<path d="M${x} ${y}l${dx} ${dy}"/></g>
      <circle cx="${x}" cy="${y}" r="5" fill="none" stroke="${color}" stroke-width="2"/>
      <g transform="translate(${x+dx} ${y+dy}) scale(.82)">${marker(role)}</g></g>`;
  }).join('') : '';
  const line=pins.Entry && pins.Cover ? `<line x1="${dots[0].x}" y1="${dots[0].y}" x2="${dots[1].x}" y2="${dots[1].y}" stroke="#faf7ec" stroke-width="2.5" stroke-dasharray="6 4"/>` : '';
  return `<svg viewBox="-24 -24 ${w+48} ${h+48}" aria-hidden="true">
    <rect data-plane width="${w}" height="${h}" fill="#142431" rx="5"/>
    <path class="floor" fill="#476b80" fill-rule="evenodd" stroke="#96bbcb" stroke-width=".85" d="${area}"/>
    <path stroke="#cfe1eb" stroke-opacity=".55" stroke-width="1.4" stroke-dasharray="4 5" d="M${w/3} 0v${h}M${2*w/3} 0v${h}"/>
    ${cells}${trails}${line}${badges.map(b=>b[0]).join('')}${labels}${badges.map(b=>b[1]).join('')}
  </svg>`;
}

function pinPicker(role,pin=null) {
  const coach=role==='Coach';
  const label=coach?'Intended spot':'Where will you go?';
  return `<div class="pin-picker" data-role="${role}" data-pin-value="${escapeHtml(JSON.stringify(pin))}">
    <div class="pin-heading"><strong>${label}</strong>
      <span>${pin?'✓ '+sideOf(pin):coach?'Optional':''}</span>
      <button type="button" data-clear-pin aria-pressed="${!pin}">${coach?'Clear':'Unknown'}</button></div>
    <button type="button" class="pin-map" aria-label="${label} ${title(arena())}. Defenders start at the top. Attackers start at the bottom. ${sideOf(pin)}. Tap or use arrow keys to move.">
      ${mapDrawing({[role]:pin})}
      ${mapSides()}
      <span class="map-hint">${pin?'Tap to move':'Tap to mark'}</span>
    </button>
    <div class="map-key input-key">${Object.keys(pinRoles).map(name=>
      `<span>${keyIcon(name)}${name}</span>`).join('')}</div>
  </div>`;
}

function pinFromTap(event,button) {
  if(button.hasAttribute('data-clear-pin')) return null;
  const box=button.querySelector('[data-plane]').getBoundingClientRect();
  if(!event.detail && !event.clientX && !event.clientY) return JSON.parse(button.closest('.pin-picker').dataset.pinValue) || {x:.5,y:.5};
  const x=(event.clientX-box.left)/box.width,y=(event.clientY-box.top)/box.height;
  if(x<0||x>1||y<0||y>1) return;
  return {x,y};
}

function setPin(picker,pin) {
  if(pin===undefined) return;
  if(picker.dataset.role==='Coach'){
    if(busy) return;
    sessionStorage.setItem(draftKey()+'-pin',JSON.stringify(pin));
    picker.outerHTML=pinPicker('Coach',pin);
  } else if(player) sendSeat('draft',{answer:{pin,route:null}});
  else saveSharedPin(pin);
}

// Keyboard input uses the same save path as touch. Preserve focus across a redraw.
function restoreMapFocus() {
  if(stage.dataset.focusMap) {
    stage.querySelector('.pin-picker .pin-map')?.focus({preventScroll:true});
    delete stage.dataset.focusMap;
  }
}
stage.addEventListener('keydown',event=>{
  if(!event.target.matches('button.pin-map')) return;
  const delta={ArrowUp:[0,-1],ArrowDown:[0,1],ArrowLeft:[-1,0],ArrowRight:[1,0]}[event.key];
  if(!delta) return;
  event.preventDefault();
  if(event.target.disabled) return;
  const picker=event.target.closest('.pin-picker');
  const step=(v,d)=>Math.max(0,Math.min(1,v+d*.025));
  stage.dataset.focusMap='1';
  const move=from=>({x:step(from?.x??.5,delta[0]),y:step(from?.y??.5,delta[1])});
  if(player) sendSeat('draft',{move});
  else setPin(picker,move(JSON.parse(picker.dataset.pinValue)));
  if(!busy) restoreMapFocus();
});
stage.addEventListener('click',event=>{
  const button=event.target.closest('button.pin-map,[data-clear-pin]');
  if(!button || button.disabled) return;
  if(!event.detail) stage.dataset.focusMap='1';
  setPin(button.closest('.pin-picker'),pinFromTap(event,button));
  if(!busy) restoreMapFocus();
});

const findingPositions = 'Finding player positions in completed rounds…';

// Patch only the evidence. Keep the retry form, replay and previous-pin toggle intact.
function updateHeat(next) {
  if (!state?.conditions.heatPending || next.conditions.heatPending ||
      next.phase!=='REVEALED' || next.attempt!==state.attempt) return false;
  const map=stage.querySelector('.comparison-map');
  const fresh=document.createElement('template');
  fresh.innerHTML=comparisonMap(next.conditions);
  map.querySelector('.pin-map').replaceWith(fresh.content.querySelector('.pin-map'));
  const note=map.querySelector('.heat-key'), result=fresh.content.querySelector('.heat-key');
  if (result) note.replaceWith(result);
  else note.remove();
  state=next;
  return true;
}

function comparisonMap(conditions=state.conditions) {
  const {entry,cover,coach}=state.placement || {};
  const pins={Entry:entry,Cover:cover,Coach:coach};
  const frame=mapFrame(), {width,height}=frame;
  const distance=entry&&cover ? 100*Math.hypot(entry.x-cover.x,(entry.y-cover.y)*height/width) : null;
  const side=state.receipt[0].status==='SAME'?'Same side':'Different sides';
  const comparison=distance===null?'Distance unknown':
    distance===0?'Entry + Cover · Same spot':
    side+' · '+(Math.round(distance)||'&lt;1')+'% of map width';
  const all=conditions.heat || [];
  const heat=[];
  let omitted=0;
  if(frame.mask) for(const cell of all) {
    if(insideFrame(cell,frame.mask)) heat.push(cell);
    else omitted+=cell.count;
  }
  const heatKey=heat.length ? '▧ '+esc(conditions.heatLabel)+' casts · brighter = more' :
    conditions.heatPending ? findingPositions : conditions.heatUnavailable ? 'Cast locations unavailable.' : '';
  const clipped=omitted ? omitted+(omitted===1?' cast':' casts')+' outside the frame.' : '';
  const heatNote=[heatKey,clipped].filter(Boolean).join(' ');
  const legend=Object.entries(pins).map(([role,pin])=>
    `<span>${keyIcon(role)}${role} · ${pin?sideOf(pin):role==='Coach'?'None':'Unknown'}</span>`).join('');
  return `<section class="comparison-map" aria-label="Revealed positions">
    <strong class="separation">${comparison}</strong>
    <div class="pin-map">${mapDrawing(pins,true,frame,heat)}${mapSides()}</div>
    <div class="map-key">${legend}
      ${state.previous?.entry || state.previous?.cover ?
        `<label class="history" title="Try ${String(state.attempt-1).padStart(2,'0')}"><input type="checkbox" checked>Previous pins</label>` : ''}</div>
    ${heatNote?`<div class="heat-key${conditions.heatPending?' loading':''}" role="status">${heatNote}</div>`:''}
  </section>`;
}

stage.addEventListener('change',event=>{
  if(event.target.matches('.history input')) {
    event.target.closest('.comparison-map').classList.toggle('hide-prior',!event.target.checked);
  }
});

if (player) {
  sendSeat=send;
  const form=el('join');
  // Opening another invitation in this tab can be a fragment-only navigation.
  // Reinitialize before accepting any input for the new room.
  window.addEventListener('hashchange',()=>{
    if (location.hash) location.reload();
  });
  const link=location.hash.slice(1);
  if (link) {
    sessionStorage.setItem('seat',link);
    history.replaceState(null,'',location.pathname);
  }
  const token=sessionStorage.getItem('seat');
  // A device secret stays in this browser. A forwarded URL contains only the invitation.
  const key='call-receipt-device';
  if (!localStorage.getItem(key)) localStorage.setItem(key,crypto.randomUUID().replaceAll('-','')+crypto.randomUUID().replaceAll('-',''));
  const device=localStorage.getItem(key);
  const valid=/^[0-9a-f]{64}$/.test(token||'');
  let timer;
  const pending=[];
  // Serialize quick taps behind in-flight saves and polls. Never carry an
  // unsaved tap (especially Lock) across a disconnect or into a new try.
  function draw() {
    form.hidden=true;
    document.body.classList.toggle('revealed',state.phase==='REVEALED');
    const locked=state.role==='A'?state.lockedA:state.lockedB;
    el('nav-mode').textContent=roleName(state.role)+' · Try '+String(state.attempt).padStart(2,'0');
    if (state.phase==='REVEALED') {
      stage.innerHTML=receipt();
      return;
    }
    const c=state.conditions;
    stage.innerHTML=(c.brief?roundCard(c):'')+(locked ?
      callCard()+`<div class="waiting"><h2>${roleName(state.role)} locked</h2>
      <p>Your coach will reveal both answers here.</p></div>` : answerForm(state.role));
  }
  async function send(action, extras={}) {
    if (busy) {
      if (action==='draft' || action==='lock') pending.push({action,extras,attempt:state.attempt});
      return;
    }
    busy=true;
    // Apply queued arrows to the last acknowledged pin, including earlier taps.
    if (extras.move) extras={answer:{pin:extras.move(state.ownAnswer?.pin),route:null}};
    if (action==='draft' || action==='lock') extras.answer={...state.ownAnswer,...extras.answer};
    clearTimeout(timer);
    let again=true;
    const deadline=pollDeadline();
    try {
      const r=await fetch('/seat',{method:'POST',credentials:'omit',cache:'no-store',signal:deadline.signal,
        headers:{'Content-Type':'application/json','X-Call-Receipt':'1'},
        body:JSON.stringify({token,device,action,attempt:state?.attempt,revision:state?.revision,phase:state?.phase,...extras})});
      if (r.status===403) {
        again=false;
        pending.length=0;
        stage.replaceChildren();
        form.hidden=false;
        form.reset();
        notice(state?'This room has closed. Ask your coach for a new link.':
          'Check the code. This link may be in use on another device or expired.');
        state=null;
        return;
      }
      if (r.status===409) {
        pending.length=0;
        notice((await r.text()) || 'Answer changed. Checking the latest save…');
        return;
      }
      if (r.status===204) { notice(''); return; }
      if (!r.ok) throw Error();
      const next=await r.json();
      const changed=!state || next.attempt!==state.attempt || next.phase!==state.phase || next.revision!==state.revision;
      const scroll=!state || next.attempt!==state.attempt || next.phase!==state.phase || action==='lock';
      if ((action==='poll' && next.revision!==state?.revision) ||
          next.attempt!==state?.attempt || (next.role==='A'?next.lockedA:next.lockedB)) pending.length=0;
      if (updateHeat(next)) { notice(''); return; }
      state=next;
      notice('');
      if (changed) {
        try { draw(); restoreMapFocus(); }
        catch (error) {
          // Don't acknowledge a revision that never reached the screen. A poll
          // without a cursor requests a complete view, even after a saved lock.
          state=null;
          stage.replaceChildren();
          throw error;
        }
      }
      if (scroll) window.scrollTo(0,0);
    } catch {
      pending.length=0;
      notice('Connection lost. Reconnecting to your last saved answer…');
    } finally {
      deadline.clear();
      busy=false;
      const next=pending.shift();
      if (next && next.attempt===state?.attempt) send(next.action,next.extras);
      else if (again) timer=setTimeout(()=>send('poll'),1200);
    }
  }
  stage.addEventListener('click',event=>{
    const button=event.target.closest('button');
    if (!button) return;
    if (button.id==='replay') return replay(button);
    if (button.dataset.key) send('draft',{answer:{[button.dataset.key]:button.dataset.value||null}});
    if (button.dataset.action==='lock') send('lock');
  });
  form.onsubmit=event=>{
    event.preventDefault();
    send('join',{code:form.elements.code.value.toUpperCase().trim()});
  };
  if (!valid) {
    form.hidden=true;
    notice('Open the private link from your coach.');
  } else if (!link) {
    form.hidden=true;
    send('poll');
  }
}
